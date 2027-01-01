package io.github.bydavy.openliene

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.bydavy.openliene.image.Fit
import io.github.bydavy.openliene.image.LoadedPhoto
import io.github.bydavy.openliene.image.PhotoLoader
import io.github.bydavy.openliene.printer.PrinterController
import io.github.bydavy.openliene.printer.PrinterUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException

/**
 * Unit tests for [LieneViewModel] state transitions, with the repository and
 * image loading injected as fakes.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class LieneViewModelTest {
    private lateinit var application: Application
    private lateinit var repository: FakePrinterController
    private lateinit var photoLoader: FakePhotoLoader
    private lateinit var viewModel: LieneViewModel

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        repository = FakePrinterController()
        photoLoader = FakePhotoLoader()
        viewModel = LieneViewModel(application, repository, photoLoader)
    }

    // ---------- repository delegation ----------

    @Test
    fun connectDelegatesToTheRepository() {
        viewModel.connect()
        assertEquals(1, repository.connectCalls)
    }

    @Test
    fun printerStateIsTheRepositoryState() {
        repository.stateFlow.value = PrinterUiState(busy = true)
        assertTrue(viewModel.printer.value.busy)
    }

    // ---------- single-photo editor ----------

    @Test
    fun copiesAreClampedToOneToNine() {
        viewModel.setCopies(0)
        assertEquals(1, viewModel.editor.value.copies)
        viewModel.setCopies(42)
        assertEquals(9, viewModel.editor.value.copies)
        viewModel.setCopies(5)
        assertEquals(5, viewModel.editor.value.copies)
    }

    @Test
    fun zoomOnlyAppliesInFillMode() {
        viewModel.setZoom(3f)
        assertEquals(1f, viewModel.editor.value.zoom)

        viewModel.setFit(Fit.Cover)
        viewModel.setZoom(3f)
        assertEquals(3f, viewModel.editor.value.zoom)

        viewModel.setZoom(100f)
        assertEquals(8f, viewModel.editor.value.zoom)
    }

    @Test
    fun changingFitResetsZoomAndPan() {
        viewModel.setFit(Fit.Cover)
        viewModel.setZoom(4f)
        viewModel.setFit(Fit.Contain)

        val editor = viewModel.editor.value
        assertEquals(Fit.Contain, editor.fit)
        assertEquals(1f, editor.zoom)
        assertEquals(0f, editor.panX)
        assertEquals(0f, editor.panY)
    }

    // ---------- loading ----------

    @Test
    fun loadImageStoresSourcePreviewAndName() {
        photoLoader.photos[URI_A] = LoadedPhoto(bitmap(20, 30), "holiday.jpg")

        viewModel.loadImage(URI_A)
        // The load can complete before this line on fast schedulers
        // (viewModelScope starts on Main.immediate), so only assert the
        // final state, which is replaced atomically.
        awaitUntil { viewModel.editor.value.source != null }

        val editor = viewModel.editor.value
        assertFalse(editor.loading)
        assertEquals("holiday.jpg", editor.fileName)
        assertEquals(20, editor.source?.width)
        assertEquals(30, editor.preview?.height)
    }

    @Test
    fun loadImageFailureReportsTheError() {
        photoLoader.failure = IOException("boom")

        viewModel.loadImage(URI_A)
        awaitUntil { viewModel.editor.value.error != null }

        assertEquals("boom", viewModel.editor.value.error)
        assertFalse(viewModel.editor.value.loading)
    }

    @Test
    fun loadCollageWithFewerThanTwoPhotosReportsAnError() {
        viewModel.loadCollage(listOf(URI_A))
        assertEquals(
            application.getString(R.string.error_collage_min),
            viewModel.message.value,
        )
    }

    @Test
    fun loadCollageBuildsPhotosAndLayouts() {
        photoLoader.photos[URI_A] = LoadedPhoto(bitmap(20, 30), "a.jpg")
        photoLoader.photos[URI_B] = LoadedPhoto(bitmap(25, 30), "b.jpg")
        photoLoader.photos[URI_C] = LoadedPhoto(bitmap(20, 25), "c.jpg")

        viewModel.loadCollage(listOf(URI_A, URI_B, URI_C))
        awaitUntil { viewModel.collage.value != null }

        val collage = requireNotNull(viewModel.collage.value)
        assertEquals(3, collage.photos.size)
        assertEquals(4, collage.layouts.size)
        assertNotNull(collage.preview)
        assertEquals(collage.layouts.first().id, collage.layout.id)
    }

    // ---------- collage editing ----------

    @Test
    fun collageCopiesAreClamped() {
        loadTwoPhotoCollage()
        viewModel.setCollageCopies(0)
        assertEquals(1, viewModel.collage.value?.copies)
        viewModel.setCollageCopies(99)
        assertEquals(9, viewModel.collage.value?.copies)
    }

    @Test
    fun randomizeChangesThePhotoOrder() {
        loadTwoPhotoCollage()
        val before = viewModel.collage.value?.photos
        viewModel.randomizeCollagePhotos()
        val after = viewModel.collage.value?.photos
        assertNotEquals(before, after)
        assertEquals(before?.toSet(), after?.toSet())
    }

    @Test
    fun rotatingACollagePhotoAdvancesRotationAndResetsTheFrame() {
        loadTwoPhotoCollage()
        viewModel.rotateCollagePhoto(0)
        assertEquals(90, viewModel.collage.value?.photos?.get(0)?.frame?.rotation)

        viewModel.applyCollagePhotoGesture(
            index = 0,
            zoomChange = 3f,
            panPxX = 40f,
            panPxY = 40f,
            viewportWidth = 200f,
            viewportHeight = 300f,
        )
        assertEquals(3f, viewModel.collage.value?.photos?.get(0)?.frame?.zoom ?: 0f, 0.01f)

        viewModel.rotateCollagePhoto(0)
        val frame = requireNotNull(viewModel.collage.value).photos[0].frame
        assertEquals(180, frame.rotation)
        assertEquals(1f, frame.zoom, 0.001f)
        assertEquals(0f, frame.panX, 0.001f)
        assertEquals(0f, frame.panY, 0.001f)
    }

    @Test
    fun resetCollagePhotoRestoresTheDefaultFrame() {
        loadTwoPhotoCollage()
        viewModel.rotateCollagePhoto(0)
        viewModel.resetCollagePhoto(0)
        val frame = requireNotNull(viewModel.collage.value).photos[0].frame
        assertEquals(0, frame.rotation)
        assertEquals(1f, frame.zoom, 0.001f)
    }

    @Test
    fun layoutAndBordersSelectionUpdateTheCollage() {
        loadTwoPhotoCollage()
        val second = requireNotNull(viewModel.collage.value).layouts[1]
        viewModel.selectCollageLayout(second)
        assertEquals(second.id, viewModel.collage.value?.layout?.id)

        viewModel.setCollageBorders(false)
        assertFalse(viewModel.collage.value?.borders ?: true)
    }

    @Test
    fun collageStageTransitionsAndClose() {
        loadTwoPhotoCollage()
        viewModel.openCollagePhoto(0)
        assertEquals(0, viewModel.collage.value?.editingPhoto)
        viewModel.closeCollagePhotoEditor()
        assertNull(viewModel.collage.value?.editingPhoto)

        viewModel.openCollagePreview()
        assertEquals(CollageStage.PrintPreview, viewModel.collageStage.value)
        viewModel.backToCollageEditor()
        assertEquals(CollageStage.Editor, viewModel.collageStage.value)

        viewModel.closeCollage()
        assertNull(viewModel.collage.value)
        assertEquals(CollageStage.Editor, viewModel.collageStage.value)
    }

    // ---------- errors ----------

    @Test
    fun reportErrorAndDismissClearEverySurface() {
        repository.stateFlow.value = PrinterUiState(error = "printer error")
        viewModel.reportError("shared error")
        assertEquals("shared error", viewModel.message.value)
        assertEquals("printer error", viewModel.printer.value.error)

        viewModel.dismissError()
        assertNull(viewModel.message.value)
        assertNull(viewModel.editor.value.error)
        assertNull(viewModel.collage.value?.error)
        assertNull(viewModel.printer.value.error)
        assertEquals(1, repository.clearErrorCalls)
    }

    // ---------- helpers ----------

    private fun loadTwoPhotoCollage() {
        photoLoader.photos[URI_A] = LoadedPhoto(bitmap(20, 30), "a.jpg")
        photoLoader.photos[URI_B] = LoadedPhoto(bitmap(25, 30), "b.jpg")
        viewModel.loadCollage(listOf(URI_A, URI_B))
        awaitUntil { viewModel.collage.value != null }
    }

    private fun bitmap(width: Int, height: Int): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)

    /**
     * viewModelScope runs on the Robolectric main looper and some steps hop
     * through Dispatchers.IO, so idle the looper until [condition] holds.
     */
    private fun awaitUntil(timeoutMs: Long = 2_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(5)
        }
        assertFalse("Condition was not met in time", condition())
    }

    private class FakePrinterController : PrinterController {
        val stateFlow = MutableStateFlow(PrinterUiState())
        override val state: StateFlow<PrinterUiState> = stateFlow

        var connectCalls = 0
        var disconnectCalls = 0
        var refreshCalls = 0
        var resumeCalls = 0
        var cancelJobCalls = 0
        var clearErrorCalls = 0
        var clearJobCalls = 0

        override fun connect() { connectCalls++ }

        override fun disconnect() { disconnectCalls++ }

        override fun refresh() { refreshCalls++ }

        override fun resumePrinter() { resumeCalls++ }

        override fun cancelJob() { cancelJobCalls++ }

        override fun clearError() {
            clearErrorCalls++
            stateFlow.value = stateFlow.value.copy(error = null)
        }

        override fun clearJob() { clearJobCalls++ }
    }

    private class FakePhotoLoader : PhotoLoader {
        val photos = mutableMapOf<Uri, LoadedPhoto>()
        var failure: Exception? = null

        override suspend fun loadOriented(uri: Uri, maxDimension: Int): LoadedPhoto {
            failure?.let { throw it }
            return photos[uri] ?: throw IOException("No fake photo registered for $uri")
        }
    }

    private companion object {
        val URI_A: Uri = Uri.parse("content://media/ext/images/1")
        val URI_B: Uri = Uri.parse("content://media/ext/images/2")
        val URI_C: Uri = Uri.parse("content://media/ext/images/3")
    }
}
