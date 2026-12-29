package androidx.compose.ui.graphics

import java.awt.image.BufferedImage

/** Sustituto de escritorio de android.graphics.Bitmap.asImageBitmap(): de píxeles ARGB a una imagen de Compose. */
fun android.graphics.Bitmap.asImageBitmap(): ImageBitmap {
    val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    img.setRGB(0, 0, width, height, pixeles(), 0, width)
    return img.toComposeImageBitmap()
}
