package com.s26camera.app.camera

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraExtensionCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Surface
import androidx.annotation.RequiresApi
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * Teste temporário: tenta capturar acima de 12MP com o próprio app, nas câmeras
 * liberadas pelo aparelho, e registra o que o firmware aceita ou recusa.
 */
@RequiresApi(Build.VERSION_CODES.P)
class HighResProbe(private val context: Context, private val onLine: (String) -> Unit) {

    private enum class Mode { PADRAO, RESOLUCAO_MAXIMA, SAMSUNG }

    private data class Attempt(
        val cameraId: String,
        val name: String,
        val format: Int,
        val width: Int,
        val height: Int,
        val mode: Mode = Mode.PADRAO
    )

    private val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    /** Bloqueante: chamar fora da thread principal, com a câmera do app já liberada. */
    fun run() {
        onLine("Teste de alta resolução • ${Build.MODEL} • Android ${Build.VERSION.RELEASE}")
        for (id in listOf("0", "5")) {
            runCatching { describeHidden(id) }.onFailure { onLine("Câmera $id: ${short(it)}") }
        }
        val attempts = mutableListOf<Attempt>()
        for (id in listOf("0", "5")) {
            attempts += Attempt(id, "Controle JPEG 12MP", ImageFormat.JPEG, 4080, 3060)
            attempts += Attempt(id, "JPEG 24MP", ImageFormat.JPEG, 5712, 4284)
            attempts += Attempt(id, "JPEG 50MP", ImageFormat.JPEG, 8160, 6120)
            attempts += Attempt(id, "YUV 50MP", ImageFormat.YUV_420_888, 8160, 6120)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                attempts += Attempt(id, "JPEG 50MP modo máximo", ImageFormat.JPEG, 8160, 6120, Mode.RESOLUCAO_MAXIMA)
                attempts += Attempt(id, "RAW 50MP modo máximo", ImageFormat.RAW_SENSOR, 8160, 6120, Mode.RESOLUCAO_MAXIMA)
            }
            attempts += Attempt(id, "RAW10 50MP via Samsung", ImageFormat.RAW10, 8160, 6120, Mode.SAMSUNG)
            attempts += Attempt(id, "JPEG 50MP via Samsung", ImageFormat.JPEG, 8160, 6120, Mode.SAMSUNG)
        }
        for (attempt in attempts) {
            val result = runCatching { execute(attempt) }.getOrElse { "erro: ${short(it)}" }
            onLine("[câmera ${attempt.cameraId}] ${attempt.name}: $result")
            SystemClock.sleep(600)
        }
        onLine("Fim do teste.")
    }

    /** Campos próprios da Samsung que não aparecem na listagem comum de chaves. */
    private fun describeHidden(id: String) {
        val chars = manager.getCameraCharacteristics(id)
        val names = listOf(
            "samsung.android.scaler.availableHighresRawStreamConfigurations",
            "samsung.android.scaler.availableHighresYuvStreamConfigurations",
            "samsung.android.scaler.availableProRawStreamConfigurations",
            "samsung.android.scaler.availableRemosaicCropCapabilities",
            "samsung.android.unihal.mmfSize"
        )
        for (name in names) {
            val value = runCatching {
                chars.get(CameraCharacteristics.Key(name, IntArray::class.java))
                    ?.joinToString(",")?.take(200) ?: "ausente"
            }.getOrElse { "indisponível (${it.javaClass.simpleName})" }
            onLine("Câmera $id • ${name.substringAfterLast('.')} = $value")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val ext: CameraExtensionCharacteristics = manager.getCameraExtensionCharacteristics(id)
                for (type in ext.supportedExtensions) {
                    val max = ext.getExtensionSupportedSizes(type, ImageFormat.JPEG)
                        .maxByOrNull { it.width.toLong() * it.height }
                    onLine("Câmera $id • extensão $type: máx ${max ?: "N/D"}")
                }
            }.onFailure { onLine("Câmera $id • extensões: ${short(it)}") }
        }
    }

    @SuppressLint("MissingPermission")
    private fun execute(attempt: Attempt): String {
        val thread = HandlerThread("highres-probe").apply { start() }
        val handler = Handler(thread.looper)
        val executor = Executor { handler.post(it) }
        var device: CameraDevice? = null
        var reader: ImageReader? = null
        var preview: ImageReader? = null
        try {
            val opened = CountDownLatch(1)
            var openError: Int? = null
            manager.openCamera(attempt.cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    opened.countDown()
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    opened.countDown()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    openError = error
                    camera.close()
                    opened.countDown()
                }
            }, handler)
            opened.await(5, TimeUnit.SECONDS)
            val camera = device ?: return "não abriu (erro ${openError ?: "tempo esgotado"})"

            val target = ImageReader.newInstance(attempt.width, attempt.height, attempt.format, 2)
            reader = target
            val small = ImageReader.newInstance(1440, 1080, ImageFormat.YUV_420_888, 4)
            preview = small

            val previewFrames = CountDownLatch(8)
            small.setOnImageAvailableListener({ r ->
                runCatching { r.acquireLatestImage()?.close() }
                previewFrames.countDown()
            }, handler)

            val done = CountDownLatch(1)
            var outcome = "sem resposta em 10s"
            var startedAt = 0L
            target.setOnImageAvailableListener({ r ->
                runCatching {
                    r.acquireNextImage()?.use { image ->
                        val elapsed = SystemClock.elapsedRealtime() - startedAt
                        outcome = "RECEBIDO ${inspect(image, attempt)} em ${elapsed}ms"
                    }
                }.onFailure { outcome = "erro ao ler: ${short(it)}" }
                done.countDown()
            }, handler)

            val previewOutput = output(small.surface, attempt.mode, samsungOption = 1)
            val stillOutput = output(target.surface, attempt.mode, samsungOption = 2)

            val configured = CountDownLatch(1)
            var session: CameraCaptureSession? = null
            val config = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                listOf(previewOutput, stillOutput),
                executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        session = s
                        configured.countDown()
                    }

                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        configured.countDown()
                    }
                }
            )
            val repeating = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            repeating.addTarget(small.surface)
            if (attempt.mode == Mode.SAMSUNG) applySamsungKeys(repeating)
            config.sessionParameters = repeating.build()
            camera.createCaptureSession(config)
            configured.await(8, TimeUnit.SECONDS)
            val active = session ?: return "configuração recusada"

            active.setRepeatingRequest(repeating.build(), null, handler)
            if (!previewFrames.await(5, TimeUnit.SECONDS)) return "configurou, mas a prévia não iniciou"

            val still = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            still.addTarget(target.surface)
            if (attempt.mode == Mode.SAMSUNG) applySamsungKeys(still)
            if (attempt.mode == Mode.RESOLUCAO_MAXIMA && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                still.set(CaptureRequest.SENSOR_PIXEL_MODE, CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
            }
            startedAt = SystemClock.elapsedRealtime()
            active.capture(still.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureFailed(s: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                    outcome = "captura falhou (motivo ${failure.reason})"
                    done.countDown()
                }
            }, handler)
            done.await(10, TimeUnit.SECONDS)
            return outcome
        } finally {
            runCatching { device?.close() }
            SystemClock.sleep(200)
            runCatching { reader?.close() }
            runCatching { preview?.close() }
            thread.quitSafely()
        }
    }

    private fun output(surface: Surface, mode: Mode, samsungOption: Int): OutputConfiguration {
        if (mode == Mode.SAMSUNG) {
            // Método extra do firmware Samsung; se o Android não o expuser, a tentativa acusa o erro.
            val method = OutputConfiguration::class.java.getMethod(
                "semCreateOutputConfiguration",
                Int::class.javaPrimitiveType, Surface::class.java,
                Int::class.javaPrimitiveType, Int::class.javaPrimitiveType
            )
            return method.invoke(null, -1, surface, 0, samsungOption) as OutputConfiguration
        }
        val config = OutputConfiguration(surface)
        // Só a saída grande usa o modo máximo; a prévia continua no modo normal.
        if (mode == Mode.RESOLUCAO_MAXIMA && samsungOption == 2 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            config.addSensorPixelModeUsed(CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
        }
        return config
    }

    private fun applySamsungKeys(builder: CaptureRequest.Builder) {
        runCatching {
            builder.set(CaptureRequest.Key("samsung.android.control.shootingMode", Int::class.javaObjectType), 40)
        }
        runCatching {
            builder.set(CaptureRequest.Key("samsung.android.control.ssmShotMode", Int::class.javaObjectType), 2)
        }
    }

    /** Tamanho real recebido e se a imagem veio preenchida até a última linha. */
    private fun inspect(image: Image, attempt: Attempt): String {
        val buffer = image.planes[0].buffer
        if (image.format == ImageFormat.JPEG) {
            val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (attempt.width > 4080) save(bytes, "teste_${attempt.cameraId}_${attempt.mode}_${attempt.width}")
            return "${bounds.outWidth}x${bounds.outHeight}, ${bytes.size / 1024} KB"
        }
        val stride = image.planes[0].rowStride
        val start = stride * (image.height - 2)
        var filled = false
        var i = start
        while (i < minOf(start + stride, buffer.limit())) {
            if (buffer.get(i).toInt() != 0) {
                filled = true
                break
            }
            i++
        }
        return "${image.width}x${image.height}, ${if (filled) "quadro completo" else "últimas linhas VAZIAS"}"
    }

    private fun save(bytes: ByteArray, name: String) {
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "${name}_${System.currentTimeMillis()}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/S26Camera")
                }
            }
            val resolver = context.contentResolver
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)?.let { uri ->
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
            }
        }
    }

    private fun short(t: Throwable): String {
        val cause = t.cause ?: t
        return "${cause.javaClass.simpleName}: ${cause.message?.take(120)}"
    }
}
