package com.prakhar.calmlauncher.ios

/**
 * App Library grid sizes as proportions of the screen width, measured on an iPhone 17 Pro (402pt):
 * 27pt sides, 23pt between tiles, 162pt tiles; inside a tile 62pt icons, 12pt between them, 13pt padding.
 */
data class LibraryMetrics(val side: Float, val gap: Float, val tile: Float, val icon: Float, val iconGap: Float, val pad: Float) {
    companion object {
        private const val REF = 402f

        fun forWidth(widthDp: Float): LibraryMetrics {
            val k = widthDp / REF
            val side = 27f * k
            val gap = 23f * k
            val tile = (widthDp - 2 * side - gap) / 2f
            val icon = tile * 62f / 162f
            val iconGap = tile * 12f / 162f
            val pad = (tile - 2 * icon - iconGap) / 2f
            return LibraryMetrics(side, gap, tile, icon, iconGap, pad)
        }
    }
}
