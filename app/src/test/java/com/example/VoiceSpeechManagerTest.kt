package com.example

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import com.example.voice.SpeechRecognizerHandle
import com.example.voice.VoiceRecognitionState
import com.example.voice.VoiceSpeechManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VoiceSpeechManagerTest {

    private class FakeRecognizerHandle : SpeechRecognizerHandle {
        var listener: RecognitionListener? = null
        var startListeningCalls = 0
        var stopListeningCalls = 0
        var cancelCalls = 0
        var destroyCalls = 0

        override fun setRecognitionListener(listener: RecognitionListener) {
            this.listener = listener
        }

        override fun startListening(recognizerIntent: Intent) {
            startListeningCalls++
        }

        override fun stopListening() {
            stopListeningCalls++
        }

        override fun cancel() {
            cancelCalls++
        }

        override fun destroy() {
            destroyCalls++
        }
    }

    private fun resultsBundle(text: String): Bundle {
        return Bundle().apply {
            putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
        }
    }

    @Test
    fun `error 11 after stopListening rescues accumulated transcript as Success`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val handles = mutableListOf<FakeRecognizerHandle>()
        val states = mutableListOf<VoiceRecognitionState>()

        val manager = VoiceSpeechManager(
            context = context,
            onStateChange = { states.add(it) },
            availabilityChecker = { true },
            recognizerFactory = {
                FakeRecognizerHandle().also { handles.add(it) }
            }
        )

        manager.startListening("es-CO", continuousManualSend = true)
        val handle = handles.single()
        handle.listener?.onReadyForSpeech(Bundle())
        handle.listener?.onBeginningOfSpeech()
        handle.listener?.onPartialResults(resultsBundle("Pagar el recibo mañana a las tres"))

        manager.stopListening()
        assertEquals(1, handle.stopListeningCalls)

        // Simulate Android SpeechRecognizer error 11 (ERROR_SERVER_DISCONNECTED) during finalization
        handle.listener?.onError(11)

        val finalState = states.last()
        assertTrue("Expected Success state, got $finalState", finalState is VoiceRecognitionState.Success)
        assertEquals("Pagar el recibo mañana a las tres", (finalState as VoiceRecognitionState.Success).transcript)
        assertEquals(1, handle.destroyCalls)
    }

    @Test
    fun `error 11 during continuous listening commits partial and auto-recovers seamlessly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val handles = mutableListOf<FakeRecognizerHandle>()
        val states = mutableListOf<VoiceRecognitionState>()

        val manager = VoiceSpeechManager(
            context = context,
            onStateChange = { states.add(it) },
            availabilityChecker = { true },
            recognizerFactory = {
                FakeRecognizerHandle().also { handles.add(it) }
            }
        )

        manager.startListening("es-CO", continuousManualSend = true)
        val firstHandle = handles[0]
        firstHandle.listener?.onReadyForSpeech(Bundle())
        firstHandle.listener?.onBeginningOfSpeech()
        firstHandle.listener?.onPartialResults(resultsBundle("Llamar al médico"))

        // Server disconnects mid-recording with code 11
        firstHandle.listener?.onError(11)

        // Old handle destroyed immediately; state remains Listening with preserved partial
        assertEquals(1, firstHandle.destroyCalls)
        assertTrue(states.last() is VoiceRecognitionState.Listening)
        assertEquals("Llamar al médico", (states.last() as VoiceRecognitionState.Listening).partialTranscript)

        // Advance looper past backoff delay to let manager create fresh SpeechRecognizer
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)
        assertEquals(2, handles.size)

        // Stale error 11 arriving late on the already-destroyed first handle must be ignored
        firstHandle.listener?.onError(11)

        val secondHandle = handles[1]
        secondHandle.listener?.onReadyForSpeech(Bundle())
        secondHandle.listener?.onBeginningOfSpeech()
        secondHandle.listener?.onPartialResults(resultsBundle("el viernes"))

        manager.stopListening()
        secondHandle.listener?.onResults(resultsBundle("el viernes a las diez"))

        val finalState = states.last()
        assertTrue("Expected Success state, got $finalState", finalState is VoiceRecognitionState.Success)
        assertEquals("Llamar al médico el viernes a las diez", (finalState as VoiceRecognitionState.Success).transcript)
    }

    @Test
    fun `repeated error 11 exhausting retries preserves transcript in Error state without raw code`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val handles = mutableListOf<FakeRecognizerHandle>()
        val states = mutableListOf<VoiceRecognitionState>()

        val manager = VoiceSpeechManager(
            context = context,
            onStateChange = { states.add(it) },
            availabilityChecker = { true },
            recognizerFactory = {
                FakeRecognizerHandle().also { handles.add(it) }
            }
        )

        manager.startListening("es-CO", continuousManualSend = true)
        handles[0].listener?.onReadyForSpeech(Bundle())
        handles[0].listener?.onBeginningOfSpeech()
        handles[0].listener?.onPartialResults(resultsBundle("Comprar café"))

        // 1st disconnect -> retry 1
        handles[0].listener?.onError(11)
        shadowOf(Looper.getMainLooper()).idleFor(450, TimeUnit.MILLISECONDS)
        // 2nd disconnect (even if onReadyForSpeech fired!) -> retry 2
        handles[1].listener?.onReadyForSpeech(Bundle())
        handles[1].listener?.onError(11)
        shadowOf(Looper.getMainLooper()).idleFor(750, TimeUnit.MILLISECONDS)
        // 3rd disconnect -> retry 3
        handles[2].listener?.onReadyForSpeech(Bundle())
        handles[2].listener?.onError(11)
        shadowOf(Looper.getMainLooper()).idleFor(1100, TimeUnit.MILLISECONDS)
        // 4th disconnect -> exhausts retries and surfaces Error with preservedTranscript
        handles[3].listener?.onError(11)

        val finalState = states.last()
        assertTrue("Expected Error state, got $finalState", finalState is VoiceRecognitionState.Error)
        val errorState = finalState as VoiceRecognitionState.Error
        assertEquals("Comprar café", errorState.preservedTranscript)
        assertTrue(errorState.canTrySystemDialog)
        assertFalse(errorState.message.contains("código 11"))
    }

    @Test
    fun `partial result arriving during Processing after stopListening is preserved on error 11`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val handles = mutableListOf<FakeRecognizerHandle>()
        val states = mutableListOf<VoiceRecognitionState>()

        val manager = VoiceSpeechManager(
            context = context,
            onStateChange = { states.add(it) },
            availabilityChecker = { true },
            recognizerFactory = {
                FakeRecognizerHandle().also { handles.add(it) }
            }
        )

        manager.startListening("es-CO", continuousManualSend = true)
        val handle = handles.single()
        handle.listener?.onReadyForSpeech(Bundle())
        handle.listener?.onBeginningOfSpeech()

        // User taps Send just before the final partial arrives
        manager.stopListening()
        handle.listener?.onPartialResults(resultsBundle("Sacar la basura hoy"))
        handle.listener?.onError(11)

        val finalState = states.last()
        assertTrue("Expected Success state, got $finalState", finalState is VoiceRecognitionState.Success)
        assertEquals("Sacar la basura hoy", (finalState as VoiceRecognitionState.Success).transcript)
    }

    @Test
    fun `continuous mode reuses recognizer across clean segment results`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val handles = mutableListOf<FakeRecognizerHandle>()
        val states = mutableListOf<VoiceRecognitionState>()

        val manager = VoiceSpeechManager(
            context = context,
            onStateChange = { states.add(it) },
            availabilityChecker = { true },
            recognizerFactory = {
                FakeRecognizerHandle().also { handles.add(it) }
            }
        )

        manager.startListening("es-CO", continuousManualSend = true)
        val handle = handles.single()
        handle.listener?.onReadyForSpeech(Bundle())
        handle.listener?.onBeginningOfSpeech()
        handle.listener?.onResults(resultsBundle("Reunión de equipo"))

        shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS)

        // Same recognizer instance reused without destroy/recreate churn
        assertEquals(1, handles.size)
        assertEquals(2, handle.startListeningCalls)
        assertEquals(0, handle.destroyCalls)

        manager.stopListening()
        val finalState = states.last()
        assertTrue(finalState is VoiceRecognitionState.Success)
        assertEquals("Reunión de equipo", (finalState as VoiceRecognitionState.Success).transcript)
    }

    @Test
    fun `stopListening waits past 750ms for rescored onResults with N-best alternatives`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val handles = mutableListOf<FakeRecognizerHandle>()
        val states = mutableListOf<VoiceRecognitionState>()

        val manager = VoiceSpeechManager(
            context = context,
            onStateChange = { states.add(it) },
            availabilityChecker = { true },
            recognizerFactory = {
                FakeRecognizerHandle().also { handles.add(it) }
            }
        )

        manager.startListening("es-CO", continuousManualSend = true)
        val handle = handles.single()
        handle.listener?.onReadyForSpeech(Bundle())
        handle.listener?.onBeginningOfSpeech()
        handle.listener?.onPartialResults(resultsBundle("pagar la los mañana"))

        manager.stopListening()
        // Advance 1200ms (past old 750ms cutoff, still well within new 2600ms window)
        shadowOf(Looper.getMainLooper()).idleFor(1200, TimeUnit.MILLISECONDS)
        assertTrue(states.last() is VoiceRecognitionState.Processing)

        val finalBundle = Bundle().apply {
            putStringArrayList(
                SpeechRecognizer.RESULTS_RECOGNITION,
                arrayListOf("Pagar la luz mañana.", "Pagar la los mañana", "Pagar el recibo de luz mañana")
            )
            putFloatArray(SpeechRecognizer.CONFIDENCE_SCORES, floatArrayOf(0.92f, 0.71f, 0.68f))
        }
        handle.listener?.onResults(finalBundle)

        val finalState = states.last()
        assertTrue("Expected Success state, got $finalState", finalState is VoiceRecognitionState.Success)
        val success = finalState as VoiceRecognitionState.Success
        assertEquals("Pagar la luz mañana.", success.transcript)
        assertEquals(listOf("Pagar la los mañana", "Pagar el recibo de luz mañana"), success.alternatives)
        assertEquals(3, success.confidenceScores.size)
    }

    @Test
    fun `combineTranscripts deduplicates repeated boundary phrases across pauses`() {
        assertEquals(
            "Pagar el recibo de la luz",
            VoiceSpeechManager.combineTranscripts("Pagar el recibo", "el recibo de la luz")
        )
        assertEquals(
            "Mañana a las ocho pagar el internet",
            VoiceSpeechManager.combineTranscripts("Mañana a las ocho", "pagar el internet")
        )
    }

    @Test
    fun `on-device error 13 falls back seamlessly to standard recognizer`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val onDeviceHandles = mutableListOf<FakeRecognizerHandle>()
        val standardHandles = mutableListOf<FakeRecognizerHandle>()
        val states = mutableListOf<VoiceRecognitionState>()

        val manager = VoiceSpeechManager(
            context = context,
            onStateChange = { states.add(it) },
            availabilityChecker = { true },
            recognizerFactory = {
                FakeRecognizerHandle().also { standardHandles.add(it) }
            },
            onDeviceRecognizerFactory = {
                FakeRecognizerHandle().also { onDeviceHandles.add(it) }
            }
        )

        manager.startListening(
            localeTag = "es-CO",
            continuousManualSend = true,
            engineMode = com.example.voice.VoiceEngineMode.ON_DEVICE
        )

        if (VoiceSpeechManager.isOnDeviceAvailable(context)) {
            assertEquals(1, onDeviceHandles.size)
            onDeviceHandles[0].listener?.onError(13) // ERROR_LANGUAGE_UNAVAILABLE
            shadowOf(Looper.getMainLooper()).idleFor(150, TimeUnit.MILLISECONDS)
            assertEquals(1, standardHandles.size)
        } else {
            assertEquals(1, standardHandles.size)
        }
    }
}
