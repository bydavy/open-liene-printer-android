package io.github.bydavy.openliene.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory

/**
 * Decodes a checked-in test photo from `src/test/resources/photos`.
 * Provenance and CC0 licensing live in `app/src/test/resources/photos/CREDITS.md`.
 */
internal fun testPhoto(name: String): Bitmap {
    val bytes = requireNotNull(TestPhotos::class.java.getResourceAsStream("/photos/$name")) {
        "Missing test photo: /photos/$name"
    }.use { it.readBytes() }
    return requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) {
        "Could not decode test photo: /photos/$name"
    }
}

private object TestPhotos
