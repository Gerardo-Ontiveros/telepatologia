package com.example.telepatologia.phone.ui

import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.example.telepatologia.phone.PhoneViewModel
import java.util.concurrent.Executors

/** Vista previa de la camara + ImageAnalysis (640x480 aprox., YUV) que alimenta a [com.example.telepatologia.phone.camera.FrameStreamer]. */
@Composable
fun CameraPreview(vm: PhoneViewModel, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val owner = ctx as LifecycleOwner // MainActivity (ComponentActivity)
    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val executor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(owner) {
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            val provider = future.get()
            // Ambos casos de uso en 4:3 para que la vista previa y el JPEG enviado tengan el mismo encuadre.
            val ratio = AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO)
            val preview = Preview.Builder()
                .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio).build())
                .build().also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(ratio)
                        // lo mas cercano a 640x480 (si no existe, la menor resolucion superior)
                        .setResolutionStrategy(ResolutionStrategy(android.util.Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                        .build(),
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .build().also { it.setAnalyzer(executor, vm.streamer) }
            try {
                provider.unbindAll()
                val cam = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                vm.camera = cam
                vm.hasTorch = cam.cameraInfo.hasFlashUnit()
                cam.cameraControl.setLinearZoom(vm.zoom)
                if (vm.torchOn) cam.cameraControl.enableTorch(true)
            } catch (e: Exception) {
                vm.homeErrorFromCamera("No se pudo abrir la cámara: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose {
            runCatching { future.get().unbindAll() }
            vm.camera = null
        }
    }
    AndroidView({ previewView }, modifier.fillMaxSize())
}
