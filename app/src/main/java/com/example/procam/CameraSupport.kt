package com.example.procam

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata

/** O que a câmera aberta declara sobre travas e balanço de branco. Sem informação, não bloqueia nada. */
internal class CameraSupport(
    val aeLock: Boolean = true,
    val awbLock: Boolean = true,
    private val awbModes: IntArray? = null,
) {
    fun awb(mode: Int) = awbModes?.contains(mode) != false

    companion object {
        fun read(chars: CameraCharacteristics) = CameraSupport(
            aeLock = chars.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) != false,
            awbLock = chars.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) != false,
            awbModes = chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES),
        )

        /** Modo a pedir quando o escolhido não existe nesta câmera. */
        const val AWB_FALLBACK = CameraMetadata.CONTROL_AWB_MODE_AUTO
    }
}
