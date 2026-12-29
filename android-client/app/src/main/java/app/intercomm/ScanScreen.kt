package app.intercomm

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors

/** Screen 2a. */
@Composable
fun ScanScreen(onCode: (JoinCode) -> Unit, onBack: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Ink.Control)) {
        Camera(onCode)
        ScanOverlay(onBack)
    }
}

@Composable
fun ScanOverlay(onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.align(Alignment.Start).offset(x = (-6).dp).size(52.dp).clip(CircleShape).background(Ink.Background)
                .clickable(role = Role.Button, onClick = onBack),
            Alignment.Center,
        ) { Icon(painterResource(R.drawable.ic_back), "Back", tint = Ink.Text) }
        Box(Modifier.weight(1f), Alignment.Center) { Frame() }
        Text(
            "Point at the team's QR code",
            Modifier.background(Ink.Background, RoundedCornerShape(20.dp)).padding(24.dp, 16.dp),
            textAlign = TextAlign.Center, style = heading(24.sp),
        )
    }
}

@Composable
private fun Frame() {
    val corners = remember {
        PathParser().parsePathString(
            "M4 56V24A20 20 0 0 1 24 4H56M234 4h32a20 20 0 0 1 20 20v32" +
                "M286 234v32a20 20 0 0 1-20 20h-32M56 286H24a20 20 0 0 1-20-20v-32",
        ).toPath()
    }
    Canvas(Modifier.size(290.dp)) {
        scale(size.width / 290f, Offset.Zero) {
            drawPath(corners, Ink.Text, style = Stroke(7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
private fun Camera(onCode: (JoinCode) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val latestOnCode by rememberUpdatedState(onCode)
    val controller = remember { LifecycleCameraController(context) }
    DisposableEffect(owner) {
        val worker = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        controller.cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
        controller.setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
        controller.setImageAnalysisAnalyzer(worker) { image ->
            val code = image.use(::readQr)?.let(JoinCode::parse) // Ignores any other QR code.
            if (code != null) main.execute { latestOnCode(code) }
        }
        controller.bindToLifecycle(owner)
        onDispose {
            controller.unbind()
            controller.clearImageAnalysisAnalyzer()
            worker.shutdown()
        }
    }
    AndroidView({ PreviewView(it).apply { this.controller = controller } }, Modifier.fillMaxSize())
}

private fun readQr(image: ImageProxy): String? {
    val plane = image.planes[0] // Brightness only, which is all a QR code needs.
    val bytes = ByteArray(plane.buffer.remaining()).also(plane.buffer::get)
    return readQr(bytes, plane.rowStride, image.width, image.height)
}

fun readQr(brightness: ByteArray, rowStride: Int, width: Int, height: Int): String? {
    val source = PlanarYUVLuminanceSource(brightness, rowStride, height, 0, 0, width, height, false)
    return try {
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
    } catch (_: ReaderException) {
        null
    }
}
