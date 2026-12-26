# Guias da câmera

## Kitsu Motion

Toque em **Guias → Kitsu Motion**. Se você estiver em Vídeo ou Analógico, o app muda para Foto comum. O Motion usa os quadros da câmera sem aplicar o filtro do Analógico. Os ajustes do Meu LUT continuam salvos. O app permanece em Foto ao fechar o Motion.

Se o visor ainda estiver iniciando, o app aguarda a sessão. Se a câmera já estiver aberta e a sessão continuar ausente após 2,5 segundos, o app tenta retomá-la uma vez. A espera termina em até cerca de 6,5 segundos. Sair do app ou trocar de modo cancela a abertura. A captura econômica continua disponível nas câmeras sem suporte à sessão híbrida.

## Kitsu Light Meter

Toque em **Guias → Kitsu Light Meter** com o celular na vertical e enquadre um rosto de frente. O medidor funciona em Foto comum e em Foto com Analógico. Em Vídeo, tocar no medidor seleciona Foto. A opção de limpar o visor esconde as guias.

- O contorno contínuo e o ponto verde acompanham o rosto detectado. Se aparecerem vários rostos, o app prioriza o maior.
- O contorno tracejado orienta o enquadramento. Se aparecer **Guia central**, o app mede a região central e você precisa alinhar o rosto à guia.
- E e D mostram o brilho relativo nas duas bochechas, seguindo os lados da tela. Os sinais em laranja indicam luz alta na testa ou sombra nos olhos. As marcas aparecem apenas no visor.

O app prioriza os dados do Camera2 e mantém a última posição durante falhas breves de até 750 ms. Quando esses dados faltam, o detector auxiliar do Android usa um quadro reduzido do visor no executor de análise, com intervalo mínimo de 500 ms entre tentativas. A disponibilidade e a precisão dependem do aparelho, da iluminação, da distância e do ângulo do rosto. O app pausa a análise durante o Motion.

## Verificação em aparelho

1. Abra o Motion a partir de Foto e de Vídeo, com e sem Analógico. Confirme que o editor aparece uma vez e que **Cancelar** volta ao visor.
2. Capture uma sequência econômica, salve e volte a fotografar normalmente. Se a câmera aceitar o modo híbrido, repita a sequência nele.
3. Ligue o medidor e mova o rosto para os dois lados. Confira o ponto na câmera frontal e na traseira em 4:3, 16:9 e 1:1.
4. Retire o rosto do quadro por dois segundos e volte. A guia deve voltar ao tracejado e depois recuperar o ponto. Troque de lente e verifique se não há uma marca da lente anterior.
5. Teste o medidor com um filtro analógico, depois abra e feche o Motion. Confira se o medidor reaparece e se o JPEG salvo não contém as marcas.
6. Durante a abertura do Motion, coloque o app em segundo plano e volte. O editor não deve surgir sozinho.

## Verificações Kotlin

A partir da raiz do projeto, com JDK 17 ou superior e o compilador Kotlin instalado, execute no PowerShell.

```powershell
$src = 'app/src/main/java/com/example/procam'
$jar = Join-Path $env:TEMP 'kitsu-guias.jar'
kotlinc "$src/MotionPreview.kt" "$src/PortraitMeter.kt" tools/motion/GuideChecks.kt -jvm-target 17 -include-runtime -d $jar
java -jar $jar
```

Os testes exercitam o tempo de abertura, a retomada, a rotação, o espelhamento, o recorte e as medidas de luz em quadros sintéticos. A validação da câmera e da detecção facial real depende de um aparelho Android.
