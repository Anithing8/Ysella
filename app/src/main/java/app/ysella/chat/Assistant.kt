package app.ysella.chat

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/** Lets Ysella be chosen under Settings > Default apps > Digital assistant app. */
class AssistInteractionService : VoiceInteractionService()

class AssistSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AssistSession(this)
}

class AssistSession(c: Context) : VoiceInteractionSession(c) {
    override fun onCreate() {
        super.onCreate()
        setUiEnabled(false)
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        startAssistantActivity(Intent(context, AssistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun onTaskFinished(intent: Intent?, taskId: Int) {
        super.onTaskFinished(intent, taskId)
        hide()
    }
}

/** Required by the system for assistant apps. Ysella does its own listening inside the voice sheet. */
class AssistRecognitionService : RecognitionService() {
    override fun onStartListening(i: Intent?, l: Callback?) { try { l?.error(SpeechRecognizer.ERROR_CLIENT) } catch (_: Throwable) {} }
    override fun onCancel(l: Callback?) {}
    override fun onStopListening(l: Callback?) {}
}
