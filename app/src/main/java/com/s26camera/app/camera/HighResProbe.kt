package com.s26camera.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.RequiresApi
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * Teste temporário. Não captura nem configura fluxos: só lê o que o firmware declara
 * e pergunta se uma combinação seria aceita. Cada linha é gravada na hora, para
 * sobreviver a um travamento.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class HighResProbe(private val context: Context, private val onLine: (String) -> Unit) {

    private val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val cameraId = "0"

    /** Passo 1: somente leitura, a câmera não é aberta. */
    fun readFields() {
        onLine("== Passo 1: leitura de campos • ${Build.MODEL} • Android ${Build.VERSION.RELEASE}")
        val chars = manager.getCameraCharacteristics(cameraId)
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
            onLine("${name.substringAfterLast('.')} = $value")
        }
        val samsungMethod = runCatching { samsungMethod() }.isSuccess
        onLine("Método extra da Samsung acessível ao app: ${if (samsungMethod) "sim" else "não"}")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val ext = manager.getCameraExtensionCharacteristics(cameraId)
                for (type in ext.supportedExtensions) {
                    val max = ext.getExtensionSupportedSizes(type, ImageFormat.JPEG)
                        .maxByOrNull { it.width.toLong() * it.height }
                    onLine("Extensão $type: máx ${max ?: "N/D"}")
                }
            }.onFailure { onLine("Extensões: ${short(it)}") }
        }
        onLine("Fim do passo 1.")
    }

    /** Passo 2: abre a câmera e só pergunta. Chamar fora da thread principal. */
    @SuppressLint("MissingPermission")
    fun askSupport() {
        onLine("== Passo 2: consulta de suporte, sem capturar")
        val thread = HandlerThread("highres-probe").apply { start() }
        var device: CameraDevice? = null
        try {
            val opened = CountDownLatch(1)
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    opened.countDown()
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    opened.countDown()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    opened.countDown()
                }
            }, Handler(thread.looper))
            opened.await(5, TimeUnit.SECONDS)
            val camera = device
            if (camera == null) {
                onLine("A câmera não abriu.")
                return
            }
            val cases = listOf(
                Triple("Controle JPEG 12MP", ImageFormat.JPEG, 4080 to 3060),
                Triple("JPEG 24MP", ImageFormat.JPEG, 5712 to 4284),
                Triple("JPEG 50MP", ImageFormat.JPEG, 8160 to 6120),
                Triple("YUV 50MP", ImageFormat.YUV_420_888, 8160 to 6120),
                Triple("RAW 50MP", ImageFormat.RAW_SENSOR, 8160 to 6120)
            )
            for ((name, format, size) in cases) {
                onLine("$name: ${ask(camera, format, size.first, size.second, maximum = false)}")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && size.first > 4080) {
                    onLine("$name (modo máximo): ${ask(camera, format, size.first, size.second, maximum = true)}")
                }
            }
            onLine("Fim do passo 2.")
        } finally {
            runCatching { device?.close() }
            thread.quitSafely()
        }
    }

    private fun ask(camera: CameraDevice, format: Int, width: Int, height: Int, maximum: Boolean): String {
        var reader: ImageReader? = null
        return try {
            val target = ImageReader.newInstance(width, height, format, 1)
            reader = target
            val output = OutputConfiguration(target.surface)
            if (maximum && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                output.addSensorPixelModeUsed(CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
            }
            val config = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                listOf(output),
                Executor { it.run() },
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) = Unit
                    override fun onConfigureFailed(session: CameraCaptureSession) = Unit
                }
            )
            if (camera.isSessionConfigurationSupported(config)) "o sistema diz que ACEITA" else "não aceita"
        } catch (t: Throwable) {
            "sem resposta (${short(t)})"
        } finally {
            runCatching { reader?.close() }
        }
    }

    private fun samsungMethod() = OutputConfiguration::class.java.getMethod(
        "semCreateOutputConfiguration",
        Int::class.javaPrimitiveType, android.view.Surface::class.java,
        Int::class.javaPrimitiveType, Int::class.javaPrimitiveType
    )

    private fun short(t: Throwable) = "${t.javaClass.simpleName}: ${t.message?.take(100)}"
}
