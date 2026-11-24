package com.kireibox.ui.library

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

// One glyph per engine on a 24dp grid with about 2dp of margin: solid silhouettes whose details (eyes, holes, teeth) are
// cut out rather than stroked, so they still read at 16dp in a filter chip. Diagonal glyphs (Artemis, Siglus) are drawn
// level and their coordinates baked after a 45° turn, so no transform is left in the vector. Parts that overlap sit on
// separate layers, because inside one even-odd path an overlap would punch a hole.

internal object EngineIcons {
    /** Kirikiri: a koi with a forked tail, a gill line and two bubbles rising from its mouth. */
    val Kirikiri: ImageVector by lazy {
        glyph(
            "Kirikiri",
            layer(
                "M3 13C3 9.6 6.4 7.2 10.4 7.2C13.2 7.2 15.2 8.5 16.4 10.3C17.8 8.1 19.6 6.6 21.8 6.2C20.6 8.6 20 10.8 19.6 13" +
                    "C20 15.2 20.6 17.4 21.8 19.8C19.6 19.4 17.8 17.9 16.4 15.7C15.2 17.5 13.2 18.8 10.4 18.8C6.4 18.8 3 16.4 3 13Z " +
                    "M6 12a1.1 1.1 0 1 0 2.2 0a1.1 1.1 0 1 0 -2.2 0Z " +
                    "M10 9.9C11 10.8 11.5 11.9 11.5 13C11.5 14.1 11 15.2 10 16.1C10.6 15.1 10.8 14.1 10.8 13C10.8 11.9 10.6 10.9 10 9.9Z " +
                    "M2.7 5.2a1.3 1.3 0 1 0 2.6 0a1.3 1.3 0 1 0 -2.6 0Z " +
                    "M6.05 2.9a0.85 0.85 0 1 0 1.7 0a0.85 0.85 0 1 0 -1.7 0Z",
                PathFillType.EvenOdd,
            ),
        )
    }

    /** ONScripter: a pen nib (the scripter); its round breather hole is the O. */
    val Ons: ImageVector by lazy {
        glyph(
            "Ons",
            layer(
                "M8.4 2.4H15.6A0.8 0.8 0 0 1 16.4 3.2V4.4A0.8 0.8 0 0 1 15.6 5.2H8.4A0.8 0.8 0 0 1 7.6 4.4V3.2A0.8 0.8 0 0 1 8.4 2.4Z " +
                    "M7.3 6.4H16.7C17.1 8.6 19 10.4 19 13C19 15.9 16 18.6 12 21.8C8 18.6 5 15.9 5 13C5 10.4 6.9 8.6 7.3 6.4Z " +
                    "M10.1 11.4a1.9 1.9 0 1 0 3.8 0a1.9 1.9 0 1 0 -3.8 0Z " +
                    "M11.45 13.5H12.55V19.4H11.45Z",
                PathFillType.EvenOdd,
            ),
        )
    }

    /** TyranoScript: a little T-rex, jaw open on a row of teeth, with its famous tiny arm. */
    val Tyrano: ImageVector by lazy {
        glyph(
            "Tyrano",
            layer(
                "M3.5 21V11C3.5 6.5 7 3.5 12 3.5H16.5C19.5 3.5 21.5 5.5 21.5 8.5V10.1H20.4L19.85 11.1L19.3 10.1H18.1L17.55 11.1L17 10.1" +
                    "H15.8L15.25 11.1L14.7 10.1H13.4C12.8 10.1 12.6 11 13.2 11.7H21.5V13C21.5 14.4 20.4 15.5 19 15.5H13.5" +
                    "C12.4 15.5 11.5 16.4 11.5 17.5V21Z " +
                    "M15.3 7a1.25 1.25 0 1 0 2.5 0a1.25 1.25 0 1 0 -2.5 0Z " +
                    "M12.7 17.3H15.7C16.4 17.3 16.9 17.8 16.9 18.5V19.5H15.6V18.6H12.7Z",
                PathFillType.EvenOdd,
            ),
        )
    }

    /** Artemis, moon goddess and huntress: a crescent moon pierced by an arrow flying to the upper right. */
    val Artemis: ImageVector by lazy {
        glyph(
            "Artemis",
            layer("M3.04 10.65A8.5 8.5 0 1 1 13.35 20.96A7.5 7.5 0 1 0 3.04 10.65Z", PathFillType.NonZero),
            layer("M6.34 16.81L13.77 9.38L14.62 10.23L7.19 17.66Z", PathFillType.NonZero),
            layer("M19.78 4.22L15.96 4.79L19.21 8.04Z", PathFillType.NonZero),
            layer("M8.18 15.82L4.72 15.61L3.3 17.02L6.77 17.23L6.98 20.7L8.39 19.28Z", PathFillType.NonZero),
        )
    }

    /** SiglusEngine (Key): an old-fashioned key with a quatrefoil bow, laid on the diagonal. */
    val Siglus: ImageVector by lazy {
        glyph(
            "Siglus",
            layer(
                "M7.47 4.3A2.25 2.25 0 0 1 10.65 7.47A2.25 2.25 0 0 1 7.47 10.65A2.25 2.25 0 0 1 4.3 7.47A2.25 2.25 0 0 1 7.47 4.3Z " +
                    "M6.56 6.56A1.3 1.3 0 1 0 8.39 8.39A1.3 1.3 0 1 0 6.56 6.56Z",
                PathFillType.EvenOdd,
            ),
            layer(
                "M10.94 9.38L19.57 18.01L18.01 19.57L9.38 10.94Z " +
                    "M12.78 9.67L13.91 10.8L10.8 13.91L9.67 12.78Z " +
                    "M14.33 15.89L12.57 17.66L13.77 18.86L14.55 18.08L15.46 19L14.12 20.34L15.68 21.9L18.01 19.57Z",
                PathFillType.NonZero,
            ),
        )
    }

    /** FVP (Favorite): a heart with a four-point star and a small dot of starlight beside it. */
    val Fvp: ImageVector by lazy {
        glyph(
            "Fvp",
            layer(
                "M9.4 21.2C4.7 17.4 2 14.8 2 11.4C2 8.8 3.95 6.8 6.5 6.8C7.65 6.8 8.65 7.3 9.4 8.2C10.15 7.3 11.15 6.8 12.3 6.8" +
                    "C14.85 6.8 16.8 8.8 16.8 11.4C16.8 14.8 14.1 17.4 9.4 21.2Z",
                PathFillType.NonZero,
            ),
            layer(
                "M18.6 1.4C18.95 3.6 19.9 4.6 22.1 4.9C19.9 5.2 18.95 6.2 18.6 8.4C18.25 6.2 17.3 5.2 15.1 4.9" +
                    "C17.3 4.6 18.25 3.6 18.6 1.4Z " +
                    "M20 10.6a0.9 0.9 0 1 0 1.8 0a0.9 0.9 0 1 0 -1.8 0Z",
                PathFillType.NonZero,
            ),
        )
    }

    /** RealLive (CLANNAD, Little Busters!): three dango on a skewer, laid on the diagonal. */
    val RealLive: ImageVector by lazy {
        glyph(
            "RealLive",
            layer(
                "M4.01 16.74a3.25 3.25 0 1 0 6.5 0a3.25 3.25 0 1 0 -6.5 0Z M9.17 11.58a3.25 3.25 0 1 0 6.5 0a3.25 " +
                    "3.25 0 1 0 -6.5 0Z M14.34 6.41a3.25 3.25 0 1 0 6.5 0a3.25 3.25 0 1 0 -6.5 0Z",
                PathFillType.EvenOdd,
            ),
            layer(
                "M2.14 21.09L19.53 3.69L20.31 4.47L2.91 21.86Z",
                PathFillType.NonZero,
            ),
        )
    }

    /** AVG32 (Kanon, AIR): a white feather with its shaft cut out and two splits in the vane. */
    val Avg32: ImageVector by lazy {
        glyph(
            "Avg32",
            layer(
                "M5.49 18.51L5.32 17.58L5.32 16.84L5.37 16.14L5.46 15.48L5.57 14.85L5.72 14.25L5.89 13.68L6.08 " +
                    "13.12L6.3 12.59L6.54 12.09L6.8 11.6L7.09 11.14L7.39 10.7L7.72 10.28L8.06 9.88L8.43 9.49L8.81 " +
                    "9.13L9.21 8.79L10.22 9.05L11.01 9.1L10.88 8.22L11 7.59L11.48 7.33L11.98 7.08L12.5 6.85L13.03 " +
                    "6.63L13.56 6.42L14.12 6.23L14.68 6.04L15.25 5.87L15.83 5.71L16.42 5.55L17.03 5.4L17.64 5.27L18.26 " +
                    "5.15L18.93 5.07L18.93 5.07L18.8 5.68L18.63 6.26L18.45 6.83L18.27 7.39L18.07 7.95L17.87 8.49L17.66 " +
                    "9.03L17.44 9.55L17.04 9.9L16.31 9.92L16.48 10.83L16.48 11.57L16.21 12.05L15.93 12.52L15.63 " +
                    "12.97L15.33 13.41L15.01 13.84L14.67 14.25L14.32 14.65L13.96 15.03L13.58 15.39L13.18 15.74L12.7 " +
                    "16L11.74 15.8L11.32 16.12L11.38 16.92L10.95 17.24L10.44 17.48L9.92 17.71L9.39 17.92L8.82 18.1L8.24 " +
                    "18.27L7.64 18.41L7 18.52L6.32 18.58L5.49 18.51Z M5.23 18.24L17.71 6.12L17.88 6.29L5.76 18.77Z",
                PathFillType.EvenOdd,
            ),
            layer(
                "M2.45 20.84L5.48 17.64L6.36 18.52L3.16 21.55Z",
                PathFillType.NonZero,
            ),
        )
    }

    /** UK2 (AyPio's Sorcer Kingdom, an RPG): a shield with a sword cut out of it. */
    val Uk2: ImageVector by lazy {
        glyph(
            "Uk2",
            layer(
                "M12 2.3L20.2 5.4V11.6C20.2 16.4 16.8 19.9 12 21.9C7.2 19.9 3.8 16.4 3.8 11.6V5.4Z M12 5.6L12.8 " +
                    "7.2L12.8 13L15.2 13L15.2 14.4L12.8 14.4L12.8 17.6L11.2 17.6L11.2 14.4L8.8 14.4L8.8 13L11.2 13L11.2 " +
                    "7.2Z",
                PathFillType.EvenOdd,
            ),
        )
    }

    private class Layer(val pathData: String, val fillType: PathFillType)

    private fun layer(
        pathData: String,
        fillType: PathFillType,
    ) = Layer(pathData, fillType)

    private fun glyph(
        name: String,
        vararg layers: Layer,
    ): ImageVector {
        val builder = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        layers.forEach {
            builder.addPath(PathParser().parsePathString(it.pathData).toNodes(), pathFillType = it.fillType, fill = SolidColor(Color.Black))
        }
        return builder.build()
    }
}
