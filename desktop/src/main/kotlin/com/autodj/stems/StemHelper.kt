package com.autodj.stems

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.autodj.dj.stems.DemucsDsp
import java.io.EOFException
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.system.exitProcess

/** The helper process: "--stems", the model, the folder of its DLLs. Separates chunks from its input until that ends. */
fun stemHelper(args: Array<String>): Nothing {
    // Anything else that prints must not land among the answers.
    val pipe = Pipe(FileInputStream(FileDescriptor.`in`), FileOutputStream(FileDescriptor.out))
    System.setOut(System.err)
    try {
        System.setProperty("onnxruntime.native.path", args[2])
        serve(pipe, args[1])
    } catch (_: EOFException) {
        // The app closed us, or is gone.
    } catch (e: Throwable) {
        System.err.println(e)
        runCatching { pipe.failed(e.message ?: e.javaClass.simpleName) }
    }
    // Some drivers hang while tidying up; there's nothing here worth tidying.
    Runtime.getRuntime().halt(0)
    exitProcess(0)
}

private fun serve(pipe: Pipe, model: String) {
    val env = OrtEnvironment.getEnvironment()
    // The card Windows calls the fastest. Never another: a laptop's second one shares the PC's memory, and fails.
    val card = env.epDevices.firstOrNull { it.epName.contains("Dml", ignoreCase = true) && it.device.metadata["DxgiHighPerformanceIndex"] == "0" }
        ?: error("no DirectX 12 graphics card")
    System.err.println("on ${card.device.metadata["Description"]}")
    val options = OrtSession.SessionOptions().apply {
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        // DirectML's own rules: no planned buffers, one step at a time.
        setMemoryPatternOptimization(false)
        setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
        // With fusion this model comes out as noise (GTX 1650, DirectML 1.15.4).
        addConfigEntry("ep.dml.disable_graph_fusion", "1")
        addExecutionProvider(listOf(card), mapOf())
    }
    val session = env.createSession(model, options)
    val mix = FloatArray(2 * DemucsDsp.CHUNK)
    val spec = FloatArray(4 * DemucsDsp.BINS * DemucsDsp.CHUNK_FRAMES)
    val mixIn = direct(mix.size)
    val specIn = direct(spec.size)
    val freq = FloatArray(OnnxStemEngine.FREQ)
    val time = FloatArray(OnnxStemEngine.TIME)
    val mixShape = longArrayOf(1, 2, DemucsDsp.CHUNK.toLong())
    val specShape = longArrayOf(1, 4, DemucsDsp.BINS.toLong(), DemucsDsp.CHUNK_FRAMES.toLong())
    pipe.ok()
    while (true) {
        pipe.read(mix.size, mix)
        pipe.read(spec.size, spec)
        mixIn.clear(); mixIn.put(mix).flip()
        specIn.clear(); specIn.put(spec).flip()
        OnnxTensor.createTensor(env, mixIn, mixShape).use { m ->
            OnnxTensor.createTensor(env, specIn, specShape).use { s ->
                session.run(mapOf("mix" to m, "spec" to s)).use { out ->
                    (out.get("freq").get() as OnnxTensor).floatBuffer.get(freq)
                    (out.get("time").get() as OnnxTensor).floatBuffer.get(time)
                }
            }
        }
        pipe.ok()
        pipe.write(freq)
        pipe.write(time)
        pipe.flush()
    }
}

private fun direct(floats: Int): FloatBuffer = ByteBuffer.allocateDirect(floats * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
