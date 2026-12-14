package upscale.native

/** Fixed bounds for the controller's pure policy input. Never compiled into the app. */
object PageBitmap {
    fun decodeBounds(bytes: ByteArray): Pair<Int, Int> = 1000 to 1500
}
