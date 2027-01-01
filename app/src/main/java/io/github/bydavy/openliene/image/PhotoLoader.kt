package io.github.bydavy.openliene.image

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A decoded shared photo: the oriented bitmap and its display name. */
data class LoadedPhoto(
    val bitmap: Bitmap,
    val fileName: String?,
)

/**
 * Loads photos shared from other apps. [ImageStorePhotoLoader] is the
 * production implementation; ViewModel tests inject a fake.
 */
interface PhotoLoader {
    /** Decode [uri] with EXIF orientation applied, downsampled to [maxDimension]. */
    suspend fun loadOriented(uri: Uri, maxDimension: Int): LoadedPhoto
}

/** [PhotoLoader] backed by [ImageStore] and the app's cache directory. */
class ImageStorePhotoLoader(private val context: Context) : PhotoLoader {
    override suspend fun loadOriented(uri: Uri, maxDimension: Int): LoadedPhoto =
        withContext(Dispatchers.IO) {
            val (file, name) = ImageStore.copyToCache(context, uri)
            try {
                LoadedPhoto(ImageStore.loadOriented(file, maxDimension), name)
            } finally {
                file.delete()
            }
        }
}
