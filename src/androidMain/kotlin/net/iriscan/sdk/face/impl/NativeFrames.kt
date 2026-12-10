package net.iriscan.sdk.face.impl

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.core.image.NativeImage
import net.iriscan.sdk.io.InputOutputImageConvertOperationsImpl

internal actual fun nativeToImage(image: NativeImage): Image = InputOutputImageConvertOperationsImpl().convert(image)
