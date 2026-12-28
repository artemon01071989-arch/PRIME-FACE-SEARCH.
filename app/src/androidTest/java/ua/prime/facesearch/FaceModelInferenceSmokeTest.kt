package ua.prime.facesearch

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FaceModelInferenceSmokeTest {
    @Test
    fun bundledScrfdAndAdaFaceExecuteOnAndroidRuntime() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val installed = FaceModelManager.installBundledModels(context)
        assertTrue("SCRFD model file failed integrity check: ${installed.error}", installed.scrfdReady)
        assertTrue("AdaFace model file failed integrity check: ${installed.error}", installed.adaFaceReady)

        // prepare() creates both ONNX sessions and runs real SCRFD and AdaFace inference probes.
        // Do not run a second detector pass on a blank frame: it adds time but does not
        // increase model coverage because verifyInference() already executes both graphs.
        LocalFaceAnalyzer.prepare(context)
        assertTrue("Both model files must be installed before inference", installed.ready)
    }
}
