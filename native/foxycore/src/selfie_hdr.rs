//! Kitsu Selfie: same-exposure, motion-rejected temporal fusion and guided local tone mapping.
//! YUV NV21; no full-resolution floating-point image or GPU readback.
use crate::run_rows;
use std::sync::atomic::{AtomicU32, AtomicUsize, Ordering::Relaxed};

const TILE:usize=64;
const FACE_STEP:usize=16;
const SUPPORT_STEP:usize=16;
pub const MAX_FRAMES:usize=12;
const REF_WEIGHT:u32=160;
#[derive(Clone,Copy,Default)]
struct Shift { dx:i32,dy:i32,fx:u32,fy:u32,weight:u32,seam:u8 }
struct Layer<'a> { data:&'a [u8], grid:Vec<Shift>, fine:Option<FineGrid>, hits:AtomicUsize }
#[derive(Clone,Copy,Debug)]
struct FineLayout { left:usize,top:usize,cols:usize,rows:usize }
impl FineLayout {
    fn from_face(w:usize,h:usize,face:[f32;4])->Option<Self> {
        if face.iter().any(|v|!v.is_finite()) || face[2]<=0. || face[3]<=0. {return None}
        let bounds=|center:f32,span:f32,len:usize| {
            let l=((center-span*0.5)*len as f32).floor().clamp(0.,len as f32) as usize;
            let r=((center+span*0.5)*len as f32).ceil().clamp(0.,len as f32) as usize;
            let start=l/FACE_STEP*FACE_STEP;
            (start,r.saturating_sub(start).div_ceil(FACE_STEP))
        };
        let (left,cols)=bounds(face[0],face[2],w);
        let (top,rows)=bounds(face[1],face[3],h);
        if cols==0 || rows==0 {None}else{Some(Self{left,top,cols,rows})}
    }
    #[inline] fn right(self)->usize{self.left+self.cols*FACE_STEP}
    #[inline] fn bottom(self)->usize{self.top+self.rows*FACE_STEP}
    #[inline] fn contains(self,x:usize,y:usize)->bool{x>=self.left&&x<self.right()&&y>=self.top&&y<self.bottom()}
}
struct FineGrid { layout:FineLayout, shifts:Vec<Shift> }
impl Layer<'_> {
    #[inline] fn shift(&self,x:usize,y:usize,nw:usize)->(Shift,usize) {
        if let Some(f)=&self.fine {
            let l=f.layout;
            if l.contains(x,y) {
                return (f.shifts[((y-l.top)/FACE_STEP)*l.cols+(x-l.left)/FACE_STEP],FACE_STEP);
            }
        }
        (self.grid[(y/TILE)*nw+x/TILE],TILE)
    }
}
#[derive(Debug)]
pub struct Report {pub reference:usize,pub used:usize,pub coverage:usize}

fn thumb(a:&[u8],w:usize,h:usize,s:usize)->Vec<u8>{
    let (tw,th)=(w/s,h/s);
    let mut t=vec![0;tw*th];
    for y in 0..th {for x in 0..tw{
        let p=(y*s+s/2)*w+x*s+s/2;
        t[y*tw+x]=((a[p] as u32+a[p-1] as u32+a[p-w] as u32+a[p-w-1] as u32+2)/4) as u8;
    }}
    t
}
fn mean(a:&[u8])->f32 {a.iter().map(|&v|v as u64).sum::<u64>() as f32/a.len() as f32}
fn sharp(a:&[u8],anchor:&[u8],w:usize,h:usize,face:[f32;4])->f32{
    let mut total=0.;let mut n=0.;
    for y in (1..h-1).step_by(2){for x in (1..w-1).step_by(2){
        let p=y*w+x;let v=a[p];
        let fx=(x as f32/w as f32-face[0])/face[2].max(0.05);
        let fy=(y as f32/h as f32-face[1])/face[3].max(0.05);
        let weight=if fx*fx+fy*fy<0.25{3.}else{1.};
        let grad=a[p-1].abs_diff(a[p+1]) as f32+a[p-w].abs_diff(a[p+w]) as f32;
        total+=weight*(grad.min(55.)-0.45*v.abs_diff(anchor[p]) as f32-if !(20..=230).contains(&v){12.}else{0.});
        n+=weight;
    }}
    total/n.max(1.)
}

// The coarse patch search uses an explicit ARM64 NEON absolute-difference reduction.
#[inline]
fn sad16(a:&[u8],b:&[u8])->u32{
    #[cfg(target_arch="aarch64")]
    unsafe {
        use std::arch::aarch64::*;
        return vaddlvq_u8(vabdq_u8(vld1q_u8(a.as_ptr()),vld1q_u8(b.as_ptr()))) as u32;
    }
    #[cfg(not(target_arch="aarch64"))]
    a[..16].iter().zip(&b[..16]).map(|(&x,&y)|x.abs_diff(y) as u32).sum()
}
fn coarse_cost(a:&[u8],b:&[u8],w:usize,h:usize,x:i32,y:i32,dx:i32,dy:i32)->u32{
    let (xx,yy)=(x+dx,y+dy);
    if x<8 || xx<8 || x+8>w as i32 || xx+8>w as i32 || y<6 || yy<6 || y+6>=h as i32 || yy+6>=h as i32{return u32::MAX/4}
    let mut cost=0;
    for j in (-6..=6).step_by(3){
        let p=(y+j) as usize*w+(x-8) as usize;
        let q=(yy+j) as usize*w+(xx-8) as usize;
        cost+=sad16(&a[p..p+16],&b[q..q+16]);
    }
    cost
}
fn refine_cost(a:&[u8],b:&[u8],w:usize,h:usize,x:i32,y:i32,dx:i32,dy:i32)->u32{
    let (xx,yy)=(x+dx,y+dy);
    if x<15 || xx<15 || x+15>=w as i32 || xx+15>=w as i32 || y<15 || yy<15 || y+15>=h as i32 || yy+15>=h as i32{return u32::MAX/4}
    let mut c=0;
    for j in (-15..=15).step_by(5){for i in (-15..=15).step_by(5){
        let p=(y+j) as usize*w+(x+i) as usize;
        let q=(yy+j) as usize*w+(xx+i) as usize;
        c+=a[p].abs_diff(b[q]) as u32;
    }}
    c
}
fn search(mut dx:i32,mut dy:i32,steps:&[i32],cost:impl Fn(i32,i32)->u32)->(i32,i32,u32){
    let mut best=cost(dx,dy);
    for &s in steps{
        let (x,y)=(dx,dy);
        for v in -1..=1{for u in -1..=1{
            let (nx,ny)=(x+u*s,y+v*s);
            let c=cost(nx,ny);
            if c<best {best=c;dx=nx;dy=ny;}
        }}
    }
    (dx,dy,best)
}
// Full-resolution patch: 31 sampled pixels across a nominal 32-pixel block.
// Both coarse and facial alignment retain the same backward check.
fn local_shift(a:&[u8],b:&[u8],w:usize,h:usize,x:i32,y:i32,dx:i32,dy:i32,steps:&[i32],threshold:u32)->Shift{
    let (dx,dy,c)=search(dx,dy,steps,|dx,dy|refine_cost(a,b,w,h,x,y,dx,dy));
    if c>49*threshold || dx.abs()>w as i32/8 || dy.abs()>h as i32/8 {return Shift::default()}
    let (rx,ry,rc)=search(-dx,-dy,&[2,1],|u,v|refine_cost(b,a,w,h,x+dx,y+dy,u,v));
    if (dx+rx).abs()+(dy+ry).abs()>2 || rc>49*threshold {return Shift::default()}
    let cost=c/49;
    let fit=|m:u32,p:u32|->i32 {
        if m>=u32::MAX/8 || p>=u32::MAX/8{return 0}
        let curvature=m as i32+p as i32-2*c as i32;
        if curvature<(c as i32/18).max(8){return 0}
        let n=2*(m as i32-p as i32);((n+n.signum()*curvature/2)/curvature).clamp(-2,2)
    };
    let sx=4*dx+fit(refine_cost(a,b,w,h,x,y,dx-1,dy),refine_cost(a,b,w,h,x,y,dx+1,dy));
    let sy=4*dy+fit(refine_cost(a,b,w,h,x,y,dx,dy-1),refine_cost(a,b,w,h,x,y,dx,dy+1));
    let plateau=threshold/3;
    let weight=if cost<=plateau{256}else{((threshold-cost)*256/(threshold-plateau).max(1)).clamp(24,256)};
    Shift{dx:sx.div_euclid(4),dy:sy.div_euclid(4),fx:sx.rem_euclid(4) as u32,fy:sy.rem_euclid(4) as u32,weight,seam:0}
}
#[inline] fn qx(s:Shift)->i32 {4*s.dx+s.fx as i32}
#[inline] fn qy(s:Shift)->i32 {4*s.dy+s.fy as i32}
#[inline] fn differs(a:Shift,b:Shift)->bool {b.weight==0 || (qx(a)-qx(b)).abs()+(qy(a)-qy(b)).abs()>6}
fn mark_seams(out:&mut [Shift],nw:usize,nh:usize){
    for y in 0..nh{for x in 0..nw{
        let k=y*nw+x;let a=out[k];if a.weight==0{continue}
        let mut seam=0;
        if x>0&&differs(a,out[k-1]){seam|=1}
        if x+1<nw&&differs(a,out[k+1]){seam|=2}
        if y>0&&differs(a,out[k-nw]){seam|=4}
        if y+1<nh&&differs(a,out[k+nw]){seam|=8}
        out[k].seam=seam;
    }}
}
fn grid_pose(a:&[u8],b:&[u8],at:&[u8],bt:&[u8],w:usize,h:usize,s:usize,threshold:u32)->(Vec<Shift>,(f32,f32,f32)){
    let (tw,th)=(w/s,h/s);
    let pose=crate::motion::estimate(at,bt,tw,th);
    let (gx,gy,angle)=if pose.dx.is_finite()&&pose.dy.is_finite()&&pose.angle.is_finite()&&pose.dx.abs()<tw as f32*0.12&&pose.dy.abs()<th as f32*0.12&&pose.angle.abs()<0.12{
        (pose.dx,pose.dy,pose.angle)
    }else{(0.,0.,0.)};
    let (nw,nh)=(w.div_ceil(TILE),h.div_ceil(TILE));
    let mut out=vec![Shift::default();nw*nh];
    for ty in 0..nh{for tx in 0..nw{
        let x=(tx*TILE+TILE/2).min(w-16) as i32;
        let y=(ty*TILE+TILE/2).min(h-16) as i32;
        let (cx,cy)=((x/s as i32).clamp(8,tw as i32-8),(y/s as i32).clamp(6,th as i32-7));
        let (dx,dy,c)=search((gx-(cy as f32-th as f32*0.5)*angle).round() as i32,
            (gy+(cx as f32-tw as f32*0.5)*angle).round() as i32,&[3,1],|dx,dy|coarse_cost(at,bt,tw,th,cx,cy,dx,dy));
        if c>80*threshold {continue}
        out[ty*nw+tx]=local_shift(a,b,w,h,x,y,dx*s as i32,dy*s as i32,&[(s as i32/2).max(2),1],threshold);
    }}
    mark_seams(&mut out,nw,nh);
    (out,(gx*s as f32,gy*s as f32,angle))
}
#[cfg(test)]
fn grid(a:&[u8],b:&[u8],at:&[u8],bt:&[u8],w:usize,h:usize,s:usize,threshold:u32)->Vec<Shift>{
    grid_pose(a,b,at,bt,w,h,s,threshold).0
}
// Four overlapping 32x32 patches surround each 16x16 synthesis cell. Interpolate
// compatible quarter-pixel flow, not the four warped images. At motion boundaries,
// the dominant consistent cluster wins and rejected neighbors reduce confidence.
fn overlap_flow(nodes:[Shift;4])->Shift{
    let anchor=*nodes.iter().filter(|s|s.weight>0).max_by_key(|candidate|{
        let compatible=nodes.iter().filter(|&&other|!differs(**candidate,other)).map(|v|v.weight).sum::<u32>();
        (compatible,candidate.weight)
    }).unwrap_or(&Shift::default());
    if anchor.weight==0{return Shift::default()}
    let (mut sx,mut sy,mut sw)=(0i64,0i64,0i64);
    for n in nodes {
        if !differs(anchor,n) {
            let weight=n.weight as i64;
            sx+=qx(n) as i64*weight;sy+=qy(n) as i64*weight;sw+=weight;
        }
    }
    if sw<96{return Shift::default()}
    let round=|v:i64|((v+v.signum()*sw/2)/sw) as i32;
    let (sx,sy)=(round(sx),round(sy));
    Shift{dx:sx.div_euclid(4),dy:sy.div_euclid(4),fx:sx.rem_euclid(4) as u32,fy:sy.rem_euclid(4) as u32,
        weight:(sw/4) as u32,seam:0}
}
fn fine_grid(a:&[u8],b:&[u8],w:usize,h:usize,coarse:&[Shift],pose:(f32,f32,f32),l:FineLayout,threshold:u32)->FineGrid{
    let nw=w.div_ceil(TILE);
    let stride=l.cols+1;
    let mut nodes=vec![Shift::default();stride*(l.rows+1)];
    for j in 0..=l.rows{for i in 0..=l.cols{
        let x=(l.left+i*FACE_STEP).clamp(15,w-16);
        let y=(l.top+j*FACE_STEP).clamp(15,h-16);
        let parent=coarse[(y/TILE)*nw+x/TILE];
        let global=((pose.0-(y as f32-h as f32*0.5)*pose.2).round() as i32,
            (pose.1+(x as f32-w as f32*0.5)*pose.2).round() as i32);
        let parent_seed=((qx(parent)+2).div_euclid(4),(qy(parent)+2).div_euclid(4));
        let (dx,dy)=if parent.weight>0 {parent_seed}else{global};
        nodes[j*stride+i]=local_shift(a,b,w,h,x as i32,y as i32,dx,dy,&[4,2,1],threshold);
    }}
    let mut out=vec![Shift::default();l.cols*l.rows];
    for j in 0..l.rows{for i in 0..l.cols{
        let k=j*stride+i;
        out[j*l.cols+i]=overlap_flow([nodes[k],nodes[k+1],nodes[k+stride],nodes[k+stride+1]]);
    }}
    mark_seams(&mut out,l.cols,l.rows);
    // At the face/background transition, taper if coarse and fine motion disagree.
    let coarse_at=|x:usize,y:usize|coarse[(y/TILE)*nw+x/TILE];
    for j in 0..l.rows{for i in 0..l.cols{
        let k=j*l.cols+i;let v=out[k];if v.weight==0{continue}
        let x=(l.left+i*FACE_STEP+FACE_STEP/2).min(w-1);let y=(l.top+j*FACE_STEP+FACE_STEP/2).min(h-1);
        if i==0&&l.left>0&&differs(v,coarse_at(l.left-1,y)){out[k].seam|=1}
        if i+1==l.cols&&l.right()<w&&differs(v,coarse_at(l.right(),y)){out[k].seam|=2}
        if j==0&&l.top>0&&differs(v,coarse_at(x,l.top-1)){out[k].seam|=4}
        if j+1==l.rows&&l.bottom()<h&&differs(v,coarse_at(x,l.bottom())){out[k].seam|=8}
    }}
    FineGrid{layout:l,shifts:out}
}
#[inline]
fn weight_lut(t:u32)->[u32;256]{
    let t=t.max(2);let p=t/3;let span=t-p;
    std::array::from_fn(|d|{if d as u32<=p{256}else{let v=t.saturating_sub(d as u32);256*v*v/(span*span)}})
}
#[inline]
fn pixel_weight(d:u32,table:&[u32;256],wt:u32)->u32 {wt*table[d.min(255) as usize]>>8}

#[inline]
fn luma_bilinear(a:&[u8],w:usize,h:usize,x:usize,y:usize,s:Shift)->Option<u32>{
    let xx=x as i32+s.dx;let yy=y as i32+s.dy;
    if xx<0||yy<0||xx>=w as i32||yy>=h as i32{return None;}
    let p=yy as usize*w+xx as usize;
    if s.fx==0&&s.fy==0{return Some(a[p] as u32);}
    if (s.fx!=0&&xx+1>=w as i32)||(s.fy!=0&&yy+1>=h as i32){return None;}
    let x1=usize::from(s.fx!=0);let y1=usize::from(s.fy!=0)*w;
    let top=a[p] as u32*(4-s.fx)+a[p+x1] as u32*s.fx;
    let bottom=a[p+y1] as u32*(4-s.fx)+a[p+y1+x1] as u32*s.fx;
    Some((top*(4-s.fy)+bottom*s.fy+8)>>4)
}

// Catmull-Rom (a=-0.5), coefficients at quarter-pixel phases in Q7.
// Integer positions stay single-tap; one fractional axis uses four taps.
// At the image border use bilinear; clamp to the local 2x2 envelope to avoid ringing.
const CUBIC:[[i32;4];4]=[[0,128,0,0],[-9,111,29,-3],[-8,72,72,-8],[-3,29,111,-9]];
#[inline] fn dot4(v:&[u8],c:[i32;4])->i32{
    v[0] as i32*c[0]+v[1] as i32*c[1]+v[2] as i32*c[2]+v[3] as i32*c[3]
}
#[inline]
fn luma_at(a:&[u8],w:usize,h:usize,x:usize,y:usize,s:Shift)->Option<u32>{
    if s.fx==0&&s.fy==0{return luma_bilinear(a,w,h,x,y,s)}
    let xx=x as i32+s.dx;let yy=y as i32+s.dy;
    if xx<0||yy<0||xx>=w as i32||yy>=h as i32{return None}
    if (s.fx!=0&&(xx<1||xx+2>=w as i32))||(s.fy!=0&&(yy<1||yy+2>=h as i32)){
        return luma_bilinear(a,w,h,x,y,s)
    }
    let p=yy as usize*w+xx as usize;
    let (cx,cy)=(CUBIC[s.fx as usize],CUBIC[s.fy as usize]);
    let value=if s.fy==0 {
        (dot4(&a[p-1..p+3],cx)+64)>>7
    }else if s.fx==0 {
        (a[p-w] as i32*cy[0]+a[p] as i32*cy[1]+a[p+w] as i32*cy[2]+a[p+2*w] as i32*cy[3]+64)>>7
    }else{
        let top=dot4(&a[p-w-1..p-w+3],cx);
        let mid=dot4(&a[p-1..p+3],cx);
        let bot=dot4(&a[p+w-1..p+w+3],cx);
        let last=dot4(&a[p+2*w-1..p+2*w+3],cx);
        (top*cy[0]+mid*cy[1]+bot*cy[2]+last*cy[3]+8192)>>14
    };
    let px=p+usize::from(s.fx!=0);let py=p+usize::from(s.fy!=0)*w;
    let v=[a[p],a[px],a[py],a[py+usize::from(s.fx!=0)]];
    let lo=v[0].min(v[1]).min(v[2]).min(v[3]) as i32;
    let hi=v[0].max(v[1]).max(v[2]).max(v[3]) as i32;
    Some(value.clamp(lo,hi) as u32)
}

#[inline]
fn uv_at(a:&[u8],w:usize,h:usize,x:usize,y:usize,s:Shift)->Option<(u32,u32)>{
    // Interleaved NV21, one chroma sample for 2x2 luma pixels.
    let dx=4*s.dx+s.fx as i32;let dy=4*s.dy+s.fy as i32;
    let xx=(x/2) as i32+dx.div_euclid(8);
    let yy=y as i32+dy.div_euclid(8);
    let fx=dx.rem_euclid(8) as u32;let fy=dy.rem_euclid(8) as u32;
    if xx<0||yy<0||xx>=w as i32/2||yy>=h as i32/2||
        (fx!=0&&xx+1>=w as i32/2)||(fy!=0&&yy+1>=h as i32/2){return None;}
    let p=w*h+yy as usize*w+xx as usize*2;
    if fx==0&&fy==0{return Some((a[p] as u32,a[p+1] as u32));}
    let x1=usize::from(fx!=0)*2;let y1=usize::from(fy!=0)*w;
    let sample=|i:usize|{
        let p=p+i;
        let top=a[p] as u32*(8-fx)+a[p+x1] as u32*fx;
        let bottom=a[p+y1] as u32*(8-fx)+a[p+y1+x1] as u32*fx;
        (top*(8-fy)+bottom*fy+32)>>6
    };
    Some((sample(0),sample(1)))
}

#[inline]
fn seam_weight(s:Shift,x:usize,y:usize,tile:usize)->u32{
    if s.seam==0{return s.weight;}
    let taper=(tile/8).max(2);
    let mut e=taper;
    if s.seam&1!=0{e=e.min(x%tile);}
    if s.seam&2!=0{e=e.min(tile-1-x%tile);}
    if s.seam&4!=0{e=e.min(y%tile);}
    if s.seam&8!=0{e=e.min(tile-1-y%tile);}
    s.weight*(e+taper/2) as u32/(taper+taper/2) as u32
}

// Robust diagonal MAD, stratified by luminance. Texture and ISP correlations
// make this a residual estimate, not a calibrated sensor-noise measurement.
fn noise_profile(src:&[u8],w:usize,h:usize)->[f32;4]{
    let mut hist=[[0u32;64];4];let mut all=[0u32;64];
    for y in (2..h-2).step_by(7){for x in (2..w-2).step_by(7){
        let p=y*w+x;
        let (a,b,c,d)=(src[p] as i32,src[p+1] as i32,src[p+w] as i32,src[p+w+1] as i32);
        // Exclude strong coherent gradients, but not isolated noisy samples.
        if ((a+c)-(b+d)).abs()>84 || ((a+b)-(c+d)).abs()>84{continue;}
        let n=(a+d-b-c).unsigned_abs().min(63) as usize;
        let band=((a+b+c+d)/4).clamp(0,255) as usize/64;
        hist[band][n]+=1;all[n]+=1;
    }}
    let sigma=|hist:&[u32;64]|->f32{
        let half=(hist.iter().sum::<u32>()+1)/2;let mut sum=0;
        let med=hist.iter().position(|&n|{sum+=n;sum>=half}).unwrap_or(0);
        (med as f32*0.7413).clamp(0.75,18.)
    };
    let common=sigma(&all);
    std::array::from_fn(|i|if hist[i].iter().sum::<u32>()>=40{sigma(&hist[i])}else{common})
}

fn scratch(n:usize)->Option<Vec<u8>>{
    let mut v=Vec::new();v.try_reserve_exact(n).ok()?;v.resize(n,0);Some(v)
}

// Kish effective sample count: N_eff=(sum w)^2/sum(w^2). A rejected or
// nearly weightless observation cannot masquerade as an extra useful exposure.
// Q8 count -> spatial strength. Keep 100% at one sample, 6-8% at 8-12.
#[inline]
fn residual_strength(weight:u32,squared:u32)->u32 {
    const SCALE:[u32;12]=[256,176,112,76,52,38,28,20,18,16,16,16];
    let n=(weight*weight*256/squared.max(1)).clamp(256,12*256);
    let i=(n/256-1) as usize;
    let f=n%256;
    (SCALE[i]*(256-f)+SCALE[(i+1).min(11)]*f+128)>>8
}
struct SupportAccum { nw:usize, sums:Vec<AtomicU32> }
struct SupportMap { nw:usize,nh:usize, scale:Vec<u16> }
impl SupportAccum {
    fn new(w:usize,h:usize)->Self{
        let nw=w.div_ceil(SUPPORT_STEP);
        Self{nw,sums:(0..nw*h.div_ceil(SUPPORT_STEP)).map(|_|AtomicU32::new(0)).collect()}
    }
    #[inline] fn sample(&self,x:usize,y:usize,weight:u32,squared:u32){
        // One representative sample per 4x4 luma region, for both Y and VU.
        if x%4==0&&y%4==0 {
            self.sums[(y/SUPPORT_STEP)*self.nw+x/SUPPORT_STEP].fetch_add(residual_strength(weight,squared),Relaxed);
        }
    }
    fn finish(self,w:usize,h:usize)->SupportMap{
        let nh=h.div_ceil(SUPPORT_STEP);
        let mut values=Vec::with_capacity(self.sums.len());
        for (k,sum) in self.sums.into_iter().enumerate(){
            let x=k%self.nw*SUPPORT_STEP;let y=k/self.nw*SUPPORT_STEP;
            let n=((w-x).min(SUPPORT_STEP).div_ceil(4)*(h-y).min(SUPPORT_STEP).div_ceil(4)) as u32;
            values.push(((sum.into_inner()+n/2)/n).clamp(16,256) as u16);
        }
        SupportMap{nw:self.nw,nh,scale:values}
    }
}
impl SupportMap {
    #[inline] fn at(&self,x:usize,y:usize)->u32{
        let xx=x.saturating_sub(SUPPORT_STEP/2);
        let yy=y.saturating_sub(SUPPORT_STEP/2);
        let (x0,y0)=((xx/SUPPORT_STEP).min(self.nw-1),(yy/SUPPORT_STEP).min(self.nh-1));
        let (x1,y1)=((x0+1).min(self.nw-1),(y0+1).min(self.nh-1));
        let (fx,fy)=((xx%SUPPORT_STEP) as u32,(yy%SUPPORT_STEP) as u32);
        let at=|x:usize,y:usize|self.scale[y*self.nw+x] as u32;
        let n=SUPPORT_STEP as u32;
        let a=at(x0,y0)*(n-fx)+at(x1,y0)*fx;
        let b=at(x0,y1)*(n-fx)+at(x1,y1)*fx;
        (a*(n-fy)+b*fy+n*n/2)/(n*n)
    }
}
#[inline] fn local_noise(fused:f32,original:f32,scale:u32)->f32{
    // An unmerged moving patch is still noisy even if the global fused MAD is low.
    fused+(original-fused).max(0.)*scale as f32/256.
}

// Two edge-aware scales (one and two pixels), with bounded coherent detail.
// Only one temporary full-resolution Y plane; pass 2 reuses the output.
fn spatial_luma(y:&mut [u8],w:usize,h:usize,noise:[f32;4],original:[f32;4],support:&SupportMap,threads:usize)->Option<()>{
    if noise.iter().chain(original.iter()).all(|&n|n<1.15){return Some(());}
    let mut tmp=scratch(y.len())?;
    let pass=|src:&[u8],dst:&mut [u8],radius:usize,stage:usize|{
        // Precompute 17 noise strata; interpolate filter strength spatially, avoiding
        // a full-resolution floating-point weight/noise surface.
        let local:[[f32;4];17]=std::array::from_fn(|q|std::array::from_fn(|i|local_noise(noise[i],original[i],q as u32*16)));
        let tables:[[[u32;256];4];17]=std::array::from_fn(|q|std::array::from_fn(|i|
            weight_lut((5.+local[q][i]*if stage==0{3.8}else{2.8}).round().clamp(7.,54.) as u32)));
        let strengths:[[u32;4];17]=std::array::from_fn(|q|std::array::from_fn(|i|{
            let n=local[q][i];
            let k=if stage==0{(n-0.8)*0.16}else{(n-1.0)*0.11};
            (k.clamp(0.,if stage==0{0.86}else{0.68})*256.) as u32
        }));
        let edge_thresholds:[[u32;4];17]=std::array::from_fn(|q|std::array::from_fn(|i|(local[q][i]*3.5+4.).round() as u32));
        run_rows(dst,w,h,threads,|ya,yb,rows|{
            for j in ya..yb{
                for x in 0..w{
                    let p=j*w+x;let c=src[p] as u32;
                    let band=(c/64) as usize;
                    let scale=support.at(x,j);
                    let q=((scale+8)/16).min(16) as usize;
                    let table=&tables[q][band];
                    let base_strength=(strengths[q][band]*scale+128)>>8;
                    if c<=16||c>=235||base_strength==0{rows[(j-ya)*w+x]=c as u8;continue;}
                    let (left,right)=(x.saturating_sub(radius),(x+radius).min(w-1));
                    let (top,bottom)=(j.saturating_sub(radius),(j+radius).min(h-1));
                    let (l,r,t,b)=(src[j*w+left] as u32,src[j*w+right] as u32,src[top*w+x] as u32,src[bottom*w+x] as u32);
                    let edge=l.abs_diff(r).max(t.abs_diff(b));
                    let mut weight=512u32;let mut sum=weight*c;
                    for (v,sp) in [(l,256),(r,256),(t,256),(b,256),
                        (src[top*w+left] as u32,128),(src[top*w+right] as u32,128),
                        (src[bottom*w+left] as u32,128),(src[bottom*w+right] as u32,128)]{
                        let q=sp*table[c.abs_diff(v) as usize]>>8;sum+=q*v;weight+=q;
                    }
                    let low=((sum+weight/2)/weight) as i32;
                    let mut strength=base_strength as i32;
                    let thr=edge_thresholds[q][band];
                    if edge>thr{strength=strength*thr as i32/edge as i32;}
                    let delta=low-c as i32;
                    let mut value=c as i32+(delta*strength+if delta>=0{128}else{-128})/256;
                    // A small, bounded detail residual only on coherent, low-noise edges.
                    if stage==1 && scale>=96 && local[q][band]<3.5 && edge>thr*2 && c.abs_diff(low as u32)>2{
                        value+=(-delta/4).clamp(-2,2);
                    }
                    rows[(j-ya)*w+x]=value.clamp(16,235) as u8;
                }
            }
        });
    };
    pass(y,&mut tmp,1,0);
    pass(&tmp,y,2,1);
    Some(())
}

// Chroma is NV21 VU, at half resolution. The guide limits color bleeding
// when nearby samples lie across a visible luma edge.
fn spatial_chroma(data:&mut [u8],w:usize,h:usize,noise:[f32;4],original:[f32;4],support:&SupportMap,threads:usize)->Option<()>{
    let (y,uv)=data.split_at_mut(w*h);
    let mut tmp=scratch(uv.len())?;
    let color=weight_lut(28);let guide=weight_lut(24);
    let strengths:[[u32;4];17]=std::array::from_fn(|q|std::array::from_fn(|i|
        (120.+local_noise(noise[i],original[i],q as u32*16)*14.).clamp(120.,224.) as u32));
    run_rows(&mut tmp,w,h/2,threads,|ya,yb,rows|{
        for j in ya..yb{for x in (0..w).step_by(2){
            let p=j*w+x;let l=y[2*j*w+x] as u32;
            let u=uv[p] as u32;let v=uv[p+1] as u32;
            let mut sw=384;let mut su=u*sw;let mut sv=v*sw;
            let xl=x.saturating_sub(2);let xr=(x+2).min(w-2);
            let jt=j.saturating_sub(1);let jb=(j+1).min(h/2-1);
            for (nx,ny) in [(xl,j),(xr,j),(x,jt),(x,jb),(xl,jt),(xr,jt),(xl,jb),(xr,jb)]{
                let q=ny*w+nx;let l2=y[2*ny*w+nx] as u32;
                let a=uv[q] as u32;let b=uv[q+1] as u32;
                let wt=color[((u.abs_diff(a)+v.abs_diff(b))/2) as usize]*guide[l.abs_diff(l2) as usize]>>8;
                sw+=wt;su+=a*wt;sv+=b*wt;
            }
            let scale=support.at(x,2*j).max(32); // small chroma floor against color speckle
            let strength=(strengths[((scale+8)/16).min(16) as usize][(l/64) as usize]*scale+128)>>8;
            let a=(su+sw/2)/sw;let b=(sv+sw/2)/sw;
            let q=(j-ya)*w+x;
            rows[q]=((u*(256-strength)+a*strength+128)>>8) as u8;
            rows[q+1]=((v*(256-strength)+b*strength+128)>>8) as u8;
        }}
    });
    uv.copy_from_slice(&tmp);Some(())
}

// Small guided filter using integral images. Input/output only at proxy resolution.
fn box_mean(src:&[f32],w:usize,h:usize,r:usize)->Vec<f32>{
    let stride=w+1;let mut integral=vec![0f64;stride*(h+1)];
    for y in 0..h {let mut row=0.;for x in 0..w {
        row+=src[y*w+x] as f64;
        integral[(y+1)*stride+x+1]=row+integral[y*stride+x+1];
    }}
    let mut out=vec![0.;w*h];
    for y in 0..h{for x in 0..w{
        let (l,t,r,b)=(x.saturating_sub(r),y.saturating_sub(r),(x+r+1).min(w),(y+r+1).min(h));
        out[y*w+x]=((integral[b*stride+r]-integral[t*stride+r]-integral[b*stride+l]+integral[t*stride+l])/((r-l)*(b-t)) as f64) as f32;
    }}
    out
}
fn tone(data:&mut [u8],w:usize,h:usize,iso:i32,backlight:bool,face:[f32;4],original_noise:[f32;4],residual_noise:[f32;4],threads:usize){
    let s=2.max(w.max(h).div_ceil(256));let (tw,th)=(w/s,h/s);
    let t=thumb(data,w,h,s);
    let mut hist=[0usize;256];for &v in &t{hist[v as usize]+=1;}
    let percentile=|q:f32|{let mut n=0;for(i,&v)in hist.iter().enumerate(){n+=v;if n>=((t.len() as f32*q) as usize).max(1){return i as f32}}255.};
    let (lo,hi)=(percentile(0.1),percentile(0.95));
    let contrast=backlight || (hi>205.&&hi-lo>115.);
    let strength=if contrast{2.5}else if iso>=900||hi<115.{1.55}else{0.55};
    // The maximum slope of the toe mapping is gain^(1/2.2).
    // Limit it using measured residual noise, before brightening shadows.
    let max_gain:[f32;4]=std::array::from_fn(|i|{
        let target=(original_noise[i]*0.90).clamp(1.8,4.5);
        let slope=(target/residual_noise[i].max(0.75)).clamp(1.02,1.75);
        slope.powf(2.2).min(3.5)
    });
    let i:Vec<f32>=t.iter().map(|&v|((v as f32-16.)/219.).clamp(0.,1.)).collect();
    let ii:Vec<f32>=i.iter().map(|v|v*v).collect();
    let m=box_mean(&i,tw,th,5);let m2=box_mean(&ii,tw,th,5);
    let a:Vec<f32>=m.iter().zip(&m2).map(|(&v,&v2)|{let var=(v2-v*v).max(0.);var/(var+0.0025)}).collect();
    let b:Vec<f32>=m.iter().zip(&a).map(|(&v,&a)|v*(1.-a)).collect();
    let ma=box_mean(&a,tw,th,5);let mb=box_mean(&b,tw,th,5);
    // Interpolate the noise-dependent gain caps between luminance-bin centers.
    // Applying a discrete cap per full-resolution pixel would introduce contouring.
    let cap_at=|v:u8|{
        let f=((v as f32-32.)/64.).clamp(0.,3.);
        let b=f.floor() as usize;
        max_gain[b]+(max_gain[(b+1).min(3)]-max_gain[b])*(f-b as f32)
    };
    let mut gains=vec![0u32;tw*th];
    for k in 0..gains.len(){
        let base=(ma[k]*i[k]+mb[k]).clamp(0.,1.);
        // Keep deep blacks anchored; preserve lights and natural skin instead of targeting a fixed face level.
        let fx=((k%tw) as f32/tw as f32-face[0])/face[2].max(0.05);
        let fy=((k/tw) as f32/th as f32-face[1])/face[3].max(0.05);
        let priority=if contrast{1.+0.10*(1.-4.*(fx*fx+fy*fy)).clamp(0.,1.)}else{1.};
        let lift=(1.-base).powi(2)*(base/0.10).clamp(0.,1.)*priority;
        let g=(strength*lift).min(cap_at(t[k])-1.);
        gains[k]=(64.*g/2.5).round().clamp(0.,64.) as u32;
    }
    let mut lut=[[0u8;256];65];
    for (k,row) in lut.iter_mut().enumerate(){let gain=1.+2.5*k as f32/64.;for (v,o) in row.iter_mut().enumerate(){
        if !(16..=235).contains(&v){*o=v as u8;continue;}
        let c=(v as f32-16.)/219.;let l=c.powf(2.2);
        let mapped=gain*l/(1.+(gain-1.)*l);
        *o=(16.+219.*mapped.powf(1./2.2)).round().clamp(16.,235.) as u8;
    }}
    let range:[u32;256]=std::array::from_fn(|d|1024/(16+d as u32));
    let axis=|len:usize,small:usize| -> Vec<(usize,usize,u32)> {
        (0..len).map(|v|{let p=v.saturating_sub(s/2);let a=(p/s).min(small-1);
            (a,(a+1).min(small-1),((p%s)*256/s) as u32)}).collect()
    };
    let xaxis=axis(w,tw);let yaxis=axis(h,th);
    run_rows(&mut data[..w*h],w,h,threads,|ya,yb,dst|{
        for y in ya..yb {let (y0,y1,fy)=yaxis[y];
            for x in 0..w{
                let (x0,x1,fx)=xaxis[x];
                let p=(y-ya)*w+x;let v=dst[p];
                // Edge-aware interpolation: give less influence to proxy cells across a strong luma edge.
                let mut sum=0u32;let mut wt=0u32;
                for (xx,yy,sw) in [(x0,y0,(256-fx)*(256-fy)),(x1,y0,fx*(256-fy)),(x0,y1,(256-fx)*fy),(x1,y1,fx*fy)]{
                    let k=yy*tw+xx;let d=v.abs_diff(t[k]) as u32;
                    let weight=(sw>>8)*range[d as usize];
                    sum+=gains[k]*weight;wt+=weight;
                }
                let g=if wt>0{((sum+wt/2)/wt).min(64)}else{gains[y0*tw+x0]};
                dst[p]=lut[g as usize][v as usize];
            }
        }
    });
}

pub fn process<T:AsRef<[u8]>>(frames:&[T],out:&mut [u8],w:usize,h:usize,iso:i32,face:[f32;4],backlight:bool,threads:usize)->Option<Report>{
    let refs:Vec<&[u8]>=frames.iter().map(|x|x.as_ref()).collect();
    process_slices(&refs,out,w,h,iso,face,backlight,threads,None)
}
pub fn prepare_proxy(a:&[u8],w:usize,h:usize)->Option<Vec<u8>>{
    let pixels=w.checked_mul(h)?;
    if w<64||h<64||w%2!=0||h%2!=0||pixels>12_500_000||a.len()!=pixels*3/2{return None}
    let s=4.max(w.max(h).div_ceil(640)).min(w.min(h)/16);
    Some(thumb(a,w,h,s))
}
pub fn process_slices(frames:&[&[u8]],out:&mut [u8],w:usize,h:usize,iso:i32,face:[f32;4],backlight:bool,threads:usize,prepared:Option<&[&[u8]]>)->Option<Report>{
    let pixels=w.checked_mul(h)?;
    if w<64||h<64||w%2!=0||h%2!=0||pixels>12_500_000||frames.is_empty()||frames.len()>MAX_FRAMES||out.len()!=pixels*3/2||frames.iter().any(|v|v.len()!=out.len()){return None}
    let s=4.max(w.max(h).div_ceil(640)).min(w.min(h)/16);
    let (tw,th)=(w/s,h/s);
    let owned;
    let refs;
    let thumbs=if let Some(p)=prepared.filter(|p|p.len()==frames.len()&&p.iter().all(|x|x.len()==tw*th)){p}else{
        owned=frames.iter().map(|a|thumb(a,w,h,s)).collect::<Vec<_>>();
        refs=owned.iter().map(|a|a.as_slice()).collect::<Vec<_>>();
        &refs
    };
    let anchor=mean(&thumbs[0]);
    let similar=|i:usize|(mean(&thumbs[i])-anchor).abs()< (anchor*0.10).max(5.);
    let reference=(0..frames.len().min(3)).filter(|&i|similar(i)).max_by(|&a,&b|
        (sharp(&thumbs[a],&thumbs[0],tw,th,face)-a as f32*0.6).total_cmp(&(sharp(&thumbs[b],&thumbs[0],tw,th,face)-b as f32*0.6))).unwrap_or(0);
    let a=&frames[reference];out.copy_from_slice(a);
    let original_noise=noise_profile(a,w,h);
    let iso_floor=(iso.max(50) as f32).sqrt()*0.10;
    let gates:[u32;4]=std::array::from_fn(|i|(7.+4.1*original_noise[i].max(iso_floor).clamp(1.5,13.)).round() as u32);
    let gate=*gates.iter().max()?;
    let lweight:[[u32;256];4]=std::array::from_fn(|i|weight_lut(gates[i]));
    let cweight=weight_lut(gate.clamp(16,32));
    let layout=FineLayout::from_face(w,h,face);
    let layers:Vec<_>=(0..frames.len()).filter(|&i|i!=reference&&similar(i)).map(|i|{
        let (grid,pose)=grid_pose(a,frames[i],thumbs[reference],thumbs[i],w,h,s,gate);
        let fine=layout.map(|l|fine_grid(a,frames[i],w,h,&grid,pose,l,gate));
        Layer{data:frames[i],grid,fine,hits:AtomicUsize::new(0)}
    }).collect();
    let nw=w.div_ceil(TILE);let coverage=AtomicUsize::new(0);
    let y_support=SupportAccum::new(w,h);let uv_support=SupportAccum::new(w,h);
    // Foreground 16px synthesis cells and background 64px cells: keep the
    // chosen shift outside the inner pixel loop, including at ROI boundaries.
    let span_end=|x:usize,y:usize|{
        let coarse=((x/TILE+1)*TILE).min(w);
        if let Some(l)=layout {
            if y>=l.top&&y<l.bottom(){
                if x<l.left{return coarse.min(l.left)}
                if x<l.right(){return ((x/FACE_STEP+1)*FACE_STEP).min(w)}
            }
        }
        coarse
    };
    let (yout,uvout)=out.split_at_mut(pixels);
    run_rows(yout,w,h,threads,|ya,yb,dst|{
        let mut hits=[0usize;MAX_FRAMES];let mut covered=0usize;
        for y in ya..yb{
            let mut start=0;
            let mut shifts=[(Shift::default(),TILE);MAX_FRAMES];
            while start<w{
                let end=span_end(start,y);
                for(k,layer)in layers.iter().enumerate(){shifts[k]=layer.shift(start,y,nw)}
                for x in start..end{
                    let p=y*w+x;let l=a[p] as u32;let mut sum=l*REF_WEIGHT;let mut weight=REF_WEIGHT;
                    let mut squared=REF_WEIGHT*REF_WEIGHT;
                    let table=&lweight[l as usize/64];
                    for(k,layer)in layers.iter().enumerate(){
                        let (sh,cell)=shifts[k];if sh.weight==0{continue}
                        let Some(b)=luma_at(layer.data,w,h,x,y,sh) else{continue};
                        let wt=seam_weight(sh,x,y,cell);
                        let weight_b=pixel_weight(l.abs_diff(b),table,wt);
                        if weight_b>0{sum+=b*weight_b;weight+=weight_b;squared+=weight_b*weight_b;hits[k]+=1}
                    }
                    dst[(y-ya)*w+x]=((sum+weight/2)/weight) as u8;
                    y_support.sample(x,y,weight,squared);
                    if weight>REF_WEIGHT+16{covered+=1}
                }
                start=end;
            }
        }
        for(k,layer)in layers.iter().enumerate(){layer.hits.fetch_add(hits[k],Relaxed);}
        coverage.fetch_add(covered,Relaxed);
    });
    run_rows(uvout,w,h/2,threads,|ya,yb,dst|{
        for y in ya..yb{
            let mut start=0;
            let mut shifts=[(Shift::default(),TILE);MAX_FRAMES];
            while start<w{
                let end=span_end(start,2*y);
                for(k,layer)in layers.iter().enumerate(){shifts[k]=layer.shift(start,2*y,nw)}
                for x in (start..end).step_by(2){
                    let p=pixels+y*w+x;let mut u=a[p] as u32*REF_WEIGHT;let mut v=a[p+1] as u32*REF_WEIGHT;
                    let mut weight=REF_WEIGHT;let mut squared=REF_WEIGHT*REF_WEIGHT;
                    let ll=a[2*y*w+x] as u32;
                    for(k,layer)in layers.iter().enumerate(){
                        let (sh,cell)=shifts[k];if sh.weight==0{continue}
                        let Some((uu,vv))=uv_at(layer.data,w,h,x,y,sh) else{continue};
                        // Chroma interpolation remains bilinear; so does its guide.
                        let Some(lq)=luma_bilinear(layer.data,w,h,x,2*y,sh) else{continue};
                        let d=(a[p].abs_diff(uu as u8) as u32+a[p+1].abs_diff(vv as u8) as u32)/2;
                        let wt=pixel_weight(d,&cweight,pixel_weight(ll.abs_diff(lq),&lweight[ll as usize/64],seam_weight(sh,x,2*y,cell)));
                        u+=uu*wt;v+=vv*wt;weight+=wt;squared+=wt*wt;
                    }
                    let q=(y-ya)*w+x;dst[q]=((u+weight/2)/weight) as u8;dst[q+1]=((v+weight/2)/weight) as u8;
                    uv_support.sample(x,2*y,weight,squared);
                }
                start=end;
            }
        }
    });
    let y_support=y_support.finish(w,h);let uv_support=uv_support.finish(w,h);
    // Alignment grids are no longer needed during spatial/tonal passes.
    let used=1+layers.iter().filter(|l|l.hits.load(Relaxed)>pixels/10).count();
    drop(layers);
    let fused_noise=noise_profile(out,w,h);
    spatial_luma(&mut out[..pixels],w,h,fused_noise,original_noise,&y_support,threads)?;
    let residual_noise=noise_profile(out,w,h);
    spatial_chroma(out,w,h,residual_noise,original_noise,&uv_support,threads)?;
    tone(out,w,h,iso,backlight,face,original_noise,residual_noise,threads);
    Some(Report{reference,used,coverage:coverage.load(Relaxed)*100/pixels})
}

#[cfg(test)]
mod tests{
    use super::*;
    fn frame(w:usize,h:usize,seed:u32,moving:bool)->Vec<u8>{
        let mut f=vec![128;w*h*3/2];let mut rng=seed;
        for y in 0..h{for x in 0..w{
            rng=rng.wrapping_mul(1664525).wrapping_add(1013904223);
            let n=((rng>>24)%9) as i32-4;
            let base=if moving&&(w/3..w/2).contains(&x)&&(h/3..h/2).contains(&y){170}else if x<w/2{55}else{218};
            f[y*w+x]=(base+n+((x/11+y/9)%3) as i32*3) as u8;
        }}f
    }
    #[test] fn hdr_lifts_shadow_keeps_highlight_chroma_and_rejects_motion(){
        let(w,h)=(256,192);let frames=vec![frame(w,h,1,false),frame(w,h,2,false),frame(w,h,3,true)];
        let mut out=frames[0].clone();let r=process(&frames,&mut out,w,h,800,[0.5,0.5,0.5,0.5],true,2).unwrap();
        assert!(r.used>=2);assert!(r.coverage>15);
        assert!(out[40*w+40]>65);assert!(out[40*w+200]<235);assert!(out[80*w+110]<110);
        assert!(out[w*h..].iter().all(|&v|v==128));assert_eq!(out.len(),frames[0].len());
    }
    #[test] fn rejects_different_exposure_and_handles_single(){
        let(w,h)=(128,96);let a=frame(w,h,1,false);let mut b=a.clone();b[..w*h].iter_mut().for_each(|v|*v=v.saturating_add(35));
        let mut out=a.clone();let r=process(&[a.clone(),b],&mut out,w,h,100,[0.5,0.5,0.5,0.5],false,1).unwrap();
        assert_eq!(r.used,1);assert_eq!(r.coverage,0);
        assert!(process(&[a],&mut out,w,h,800,[0.5,0.5,0.5,0.5],false,2).is_some());
        assert!(process::<Vec<u8>>(&[],&mut out,w,h,800,[0.5,0.5,0.5,0.5],false,1).is_none());
    }
    #[test] fn translated_texture_aligns_and_burst_reduces_noise(){
        let(w,h)=(384,256);let mut a=vec![128;w*h*3/2];let mut rng=2u32;
        for y in 0..h{for x in 0..w{
            rng=rng.wrapping_mul(1664525).wrapping_add(1013904223);
            a[y*w+x]=(65+((x/7*13+y/11*19+x/17*y/13)%125)+(rng as usize%5)) as u8;
        }}
        let mut shifted=a.clone();
        for y in 0..h{for x in 0..w{
            shifted[y*w+x]=a[y.saturating_sub(4)*w+x.saturating_sub(6)];
        }}
        let at=thumb(&a,w,h,4);let bt=thumb(&shifted,w,h,4);
        let g=grid(&a,&shifted,&at,&bt,w,h,4,22);
        assert!(g.iter().filter(|s|s.weight>0&&(s.dx-6).abs()<=1&&(s.dy-4).abs()<=1).count()>=g.len()/2);
        let frames:Vec<_>=(1..=5).map(|seed|frame(w,h,seed,false)).collect();
        let mut single=frames[0].clone();let mut multi=single.clone();
        process(&frames[..1],&mut single,w,h,400,[0.5,0.5,0.5,0.5],false,2).unwrap();
        process(&frames,&mut multi,w,h,400,[0.5,0.5,0.5,0.5],false,2).unwrap();
        let diffs=|v:&[u8]|->u64{
            let mut n=0;
            for y in 30..h-30{for x in 30..w/2-20{
                if x%11!=10{n+=v[y*w+x].abs_diff(v[y*w+x+1]) as u64;}
            }}n
        };
        assert!(diffs(&multi)<diffs(&single));
    }

    fn noisy_scene(w:usize,h:usize,seed:u32)->Vec<u8>{
        let mut f=vec![128;w*h*3/2];let mut rng=seed;
        for y in 0..h{for x in 0..w{
            rng=rng.wrapping_mul(1664525).wrapping_add(1013904223);
            let n=((rng>>24)%37) as i32-18;
            let base=if x<w/2{56}else{182};
            f[y*w+x]=(base+n).clamp(16,235) as u8;
        }}
        for p in (w*h..f.len()).step_by(2){
            rng=rng.wrapping_mul(1664525).wrapping_add(1013904223);
            f[p]=(135+((rng>>24)%25) as i32-12) as u8;
            rng=rng.wrapping_mul(1664525).wrapping_add(1013904223);
            f[p+1]=(108+((rng>>24)%25) as i32-12) as u8;
        }f
    }
    fn patch_stats(a:&[u8],w:usize,x:usize,y:usize,side:usize)->(f64,f64){
        let mut n=0.;let mut sum=0.;let mut squares=0.;
        for j in y..y+side{for i in x..x+side{let p=a[j*w+i] as f64;n+=1.;sum+=p;squares+=p*p;}}
        let mean=sum/n;(mean,(squares/n-mean*mean).max(0.).sqrt())
    }
    #[test] fn twelve_frames_reduce_noise_before_tone_and_keep_edge(){
        let(w,h)=(384,256);
        let f:Vec<_>=(1..=12).map(|i|noisy_scene(w,h,i)).collect();
        let mut o=f[0].clone();
        let r=process(&f,&mut o,w,h,1600,[0.5,0.5,0.5,0.5],true,3).unwrap();
        let (before,noise)=patch_stats(&f[0],w,30,50,80);
        let (after,residual)=patch_stats(&o,w,30,50,80);
        let (bright,_)=patch_stats(&o,w,w-120,50,80);
        eprintln!("12 frames: {:?}; mean {:.2}->{:.2}, stdev {:.2}->{:.2}",r,before,after,noise,residual);
        assert!(r.used>=8 && r.used<=12 && r.coverage>60);
        assert!(after>before+3. && residual<noise*0.65);
        assert!(bright-after>85.);
        // Check mean chroma is preserved in flat areas, not forced neutral.
        let mean_v=o[w*h..].iter().step_by(2).map(|&v|v as u64).sum::<u64>() as f64/(w*h/4) as f64;
        let mean_u=o[w*h+1..].iter().step_by(2).map(|&v|v as u64).sum::<u64>() as f64/(w*h/4) as f64;
        assert!((mean_v-135.).abs()<3. && (mean_u-108.).abs()<3.);
        let mut over=f.clone();over.push(f[0].clone());
        assert!(process(&over,&mut o,w,h,1600,[0.5;4],true,1).is_none());
    }
    #[test] fn single_noisy_frame_does_not_amplify_grain(){
        let(w,h)=(256,192);let a=noisy_scene(w,h,42);let mut out=a.clone();
        let r=process(&[a.clone()],&mut out,w,h,1800,[0.5;4],false,2).unwrap();
        let (m0,s0)=patch_stats(&a,w,25,50,64);let (m1,s1)=patch_stats(&out,w,25,50,64);
        eprintln!("single frame: mean {:.2}->{:.2}, stdev {:.2}->{:.2}",m0,m1,s0,s1);
        assert_eq!(r.used,1);assert_eq!(r.coverage,0);
        assert!(m1>=m0-2. && s1<s0*0.9);
    }

    #[test] fn local_search_estimates_fractional_translation(){
        let(w,h)=(384,256);
        let texture=|x:f32,y:f32|->u8{
            (113.+25.*(x*0.19+y*0.071).sin()+31.*(y*0.23-x*0.043).sin()+
                19.*(x*0.11+y*0.15).sin()).round().clamp(16.,235.) as u8
        };
        let mut a=vec![128;w*h*3/2];let mut b=a.clone();
        for y in 0..h{for x in 0..w{
            a[y*w+x]=texture(x as f32,y as f32);
            b[y*w+x]=texture(x as f32-3.5,y as f32+1.25);
        }}
        let g=grid(&a,&b,&thumb(&a,w,h,4),&thumb(&b,w,h,4),w,h,4,18);
        let close=g.iter().filter(|s|s.weight>0 &&
            (4*s.dx+s.fx as i32-14).abs()<=3 &&
            (4*s.dy+s.fy as i32+5).abs()<=3).count();
        let fractional=g.iter().filter(|s|s.weight>0&&(s.fx!=0||s.fy!=0)).count();
        assert!(close>=g.len()/2, "{} of {} tiles matched",close,g.len());
        assert!(fractional>=g.len()/3);
    }
    #[test] fn fractional_luma_and_chroma_interpolation_are_bounded(){
        let(w,h)=(64,64);let mut a=vec![0;w*h*3/2];
        for y in 0..h{for x in 0..w{a[y*w+x]=(x+y) as u8;}}
        let sh=Shift{dx:0,dy:0,fx:2,fy:2,weight:256,seam:0};
        assert_eq!(luma_at(&a,w,h,10,10,sh),Some(21));
        assert_eq!(luma_at(&a,w,h,w-1,h-1,sh),None);
        for y in 0..h/2{for x in (0..w).step_by(2){
            a[w*h+y*w+x]=(x+y*2) as u8;
            a[w*h+y*w+x+1]=128;
        }}
        assert_eq!(uv_at(&a,w,h,10,10,sh),Some((31,128)));
        assert_eq!(uv_at(&a,w,h,w-2,h/2-1,sh),None);
    }
    #[test] fn effective_support_uses_weight_not_nominal_frame_count(){
        assert_eq!(residual_strength(160,160*160),256);
        assert_eq!(residual_strength(12*160,12*160*160),16);
        assert!(residual_strength(160+11,160*160+11)>230);
        assert!(residual_strength(2*160,2*160*160)>residual_strength(4*160,4*160*160));
        let(w,h)=(70,66);let accum=SupportAccum::new(w,h);
        for y in (0..h).step_by(4){for x in (0..w).step_by(4){
            if x<32{accum.sample(x,y,12*160,12*160*160)}
            else{accum.sample(x,y,160,160*160)}
        }}
        let m=accum.finish(w,h);
        assert_eq!(m.at(8,8),16);
        assert_eq!(m.at(68,65),256); // partial right/bottom cells
        assert!(m.at(31,20)<m.at(36,20));
    }
    #[test] fn unsupported_area_keeps_spatial_denoise_supported_area_keeps_texture(){
        let (w,h)=(128,96);let mut y=vec![100u8;w*h];
        for j in 0..h{for i in 0..w{
            y[j*w+i]=(100i32+((i%64*13+j*19)%15) as i32-7) as u8;
        }}
        let original=y.clone();
        let nw=w.div_ceil(SUPPORT_STEP);let nh=h.div_ceil(SUPPORT_STEP);
        let support=SupportMap{nw,nh,scale:(0..nw*nh).map(|k|if k%nw<nw/2{16}else{256}).collect()};
        spatial_luma(&mut y,w,h,[3.;4],[8.;4],&support,2).unwrap();
        let delta=|x:usize|->u32{
            (16..80).flat_map(|j|(x..x+32).map(move |i|j*w+i))
                .map(|k|y[k].abs_diff(original[k]) as u32).sum()
        };
        let low=delta(16);let high=delta(80);
        eprintln!("Spatial absolute change: supported={}, unsupported={}",low,high);
        assert!(high>1000 && low*4<high);
        // The supported region is unchanged or only minimally filtered.
        assert!(low<512);
    }
    #[test] fn cubic_reconstructs_medium_frequency_better_and_does_not_ring(){
        let(w,h)=(128,96);
        let value=|x:f32,y:f32|100.+34.*(x*0.53+y*0.31).sin()+20.*(y*0.39-x*0.19).sin();
        let mut a=vec![0;w*h];
        for y in 0..h{for x in 0..w{a[y*w+x]=value(x as f32,y as f32).round() as u8}}
        let sh=Shift{dx:0,dy:0,fx:2,fy:1,weight:256,seam:0};
        let (mut e_b,mut e_c)=(0f64,0f64);
        for y in 2..h-3{for x in 2..w-3{
            let target=value(x as f32+0.5,y as f32+0.25) as f64;
            e_b+=(luma_bilinear(&a,w,h,x,y,sh).unwrap() as f64-target).powi(2);
            e_c+=(luma_at(&a,w,h,x,y,sh).unwrap() as f64-target).powi(2);
        }}
        eprintln!("Subpixel squared error: bilinear={e_b:.1}, cubic={e_c:.1}");
        assert!(e_c<e_b*0.65);
        for y in 0..h{for x in 0..w{a[y*w+x]=if x<w/2{64}else{192}}}
        for x in w/2-4..w/2+4{let v=luma_at(&a,w,h,x,10,sh).unwrap();assert!((64..=192).contains(&v))}
        assert_eq!(luma_at(&a,w,h,0,0,sh),luma_bilinear(&a,w,h,0,0,sh));
    }
    #[test] fn overlap_rejects_incompatible_motion_instead_of_averaging(){
        let good=Shift{dx:2,weight:200,..Shift::default()};
        let unrelated=Shift{dx:-5,weight:256,..Shift::default()};
        let flow=overlap_flow([good,good,good,unrelated]);
        assert_eq!(flow.dx,2);
        assert_eq!(flow.weight,150);
        assert_eq!(overlap_flow([Shift::default();4]).weight,0);
    }
    #[test] fn face_grid_tracks_local_translation_inside_coarse_tile(){
        let(w,h)=(256,192);
        let value=|x:i32,y:i32|->u8{
            (110.+38.*(x as f32*0.23+y as f32*0.12).sin()+30.*(y as f32*0.37-x as f32*0.09).sin()
                +16.*(x as f32*0.37+y as f32*0.47).sin()).round().clamp(16.,235.) as u8
        };
        let mut a=vec![128;w*h*3/2];let mut b=a.clone();
        for y in 0..h{for x in 0..w{
            a[y*w+x]=value(x as i32,y as i32);
            b[y*w+x]=if (64..176).contains(&x)&&(48..144).contains(&y) {value(x as i32-3,y as i32+2)}
                else {a[y*w+x]};
        }}
        let coarse=vec![Shift{weight:256,..Shift::default()};w.div_ceil(TILE)*h.div_ceil(TILE)];
        let l=FineLayout::from_face(w,h,[0.5,0.5,0.8,0.8]).unwrap();
        let f=fine_grid(&a,&b,w,h,&coarse,(0.,0.,0.),l,18);
        assert!(f.shifts.len()>coarse.len());
        let cell=|x:usize,y:usize|f.shifts[((y-l.top)/FACE_STEP)*l.cols+(x-l.left)/FACE_STEP];
        let c=cell(120,96);assert!(c.weight>100&&(qx(c)-12).abs()<=3&&(qy(c)+8).abs()<=3,
            "local flow dx={} dy={} weight={}",qx(c),qy(c),c.weight);
        let c=cell(40,96);assert!(c.weight>100&&qx(c).abs()<=3&&qy(c).abs()<=3);
    }

    #[test] #[ignore] fn hdr_benchmark_8mp(){
        let(w,h)=(3264,2448);
        let frames:Vec<_>=(1..=5).map(|seed|frame(w,h,seed,false)).collect();
        let mut output=frames[0].clone();
        let start=std::time::Instant::now();
        let report=process(&frames,&mut output,w,h,800,[0.5,0.5,0.5,0.5],true,3).unwrap();
        eprintln!("8MP, five frames, 3 host threads: {:?}, {:?}",start.elapsed(),report);
        assert!(report.used>=2);
    }

}
