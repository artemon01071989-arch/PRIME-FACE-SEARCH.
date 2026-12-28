package ua.prime.facesearch

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.assertTrue

@RunWith(AndroidJUnit4::class)
class FaceModelInferenceSmokeTest {
    @Test
    fun bundledScrfdAndAdaFaceExecuteOnAndroidRuntime() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val installed = FaceModelManager.installBundledModels(context)
        assertTrue("SCRFD model file failed integrity check", installed.scrfdReady)
        assertTrue("AdaFace model file failed integrity check", installed.adaFaceReady)

        // prepare() creates both ONNX sessions and runs actual SCRFD + AdaFace inference.
        LocalFaceAnalyzer.prepare(context)

        // A blank frame should still execute the detector graph and return a valid result.
        val probe = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888)
        try {
            val analysis = LocalFaceAnalyzer.analyze(context, probe)
            assertTrue("Invalid analysis dimensions", analysis.imageWidth == 640 && analysis.imageHeight == 640)
            analysis.faces.forEach { face ->
                assertTrue("Invalid SCRFD confidence", face.confidence.isFinite())
                assertTrue("AdaFace embedding must contain 512 values", face.embedding.size == 512)
                assertTrue("AdaFace embedding contains non-finite values", face.embedding.all { it.isFinite() })
            }
        } finally {
            probe.recycle()
        }
    }
}
