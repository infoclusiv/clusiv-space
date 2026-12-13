package com.example.voice

import android.content.Context
import java.util.Locale

enum class VoiceEngineMode(
    val id: String,
    val displayName: String,
    val subtitle: String
) {
    STANDARD(
        id = "standard",
        displayName = "Google Voz Mejorado (Recomendado)",
        subtitle = "Captura directa con múltiples hipótesis, puntuación automática y corrección contextual."
    ),
    ON_DEVICE(
        id = "on_device",
        displayName = "En el dispositivo (Sin internet, Android 12+)",
        subtitle = "Procesamiento local más rápido y sin cortes de red si tu teléfono tiene español descargado."
    ),
    SYSTEM_DIALOG(
        id = "system_dialog",
        displayName = "Ventana clásica de Google",
        subtitle = "Abre el diálogo nativo de Google para dictar con su interfaz de micrófono."
    );

    companion object {
        fun fromId(id: String?): VoiceEngineMode {
            return entries.firstOrNull { it.id == id } ?: STANDARD
        }
    }
}

enum class VoiceLocaleOption(
    val tag: String,
    val displayName: String
) {
    ES_CO("es-CO", "Español (Colombia)"),
    ES_419("es-419", "Español (Latinoamérica neutro)"),
    ES_MX("es-MX", "Español (México)"),
    ES_ES("es-ES", "Español (España)"),
    ES_US("es-US", "Español (EE. UU.)"),
    DEVICE_DEFAULT("system", "Idioma del dispositivo");

    companion object {
        fun fromTag(tag: String?): VoiceLocaleOption {
            return entries.firstOrNull { it.tag == tag } ?: ES_CO
        }
    }
}

object VoicePreferences {
    private const val PREFS_NAME = "voice_recognition_prefs"
    private const val KEY_ENGINE_MODE = "voice_engine_mode"
    private const val KEY_LOCALE_TAG = "voice_locale_tag"
    private const val KEY_REVIEW_BEFORE_SAVE = "voice_review_before_save"

    fun getEngineMode(context: Context): VoiceEngineMode {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return VoiceEngineMode.fromId(prefs.getString(KEY_ENGINE_MODE, VoiceEngineMode.STANDARD.id))
    }

    fun setEngineMode(context: Context, mode: VoiceEngineMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ENGINE_MODE, mode.id)
            .apply()
    }

    fun getLocaleOption(context: Context): VoiceLocaleOption {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return VoiceLocaleOption.fromTag(prefs.getString(KEY_LOCALE_TAG, VoiceLocaleOption.ES_CO.tag))
    }

    fun setLocaleOption(context: Context, option: VoiceLocaleOption) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LOCALE_TAG, option.tag)
            .apply()
    }

    fun resolveLocaleTag(context: Context): String {
        val option = getLocaleOption(context)
        if (option == VoiceLocaleOption.DEVICE_DEFAULT) {
            return Locale.getDefault().toLanguageTag().ifBlank { "es-CO" }
        }
        return option.tag
    }

    fun isReviewBeforeSaveEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_REVIEW_BEFORE_SAVE, false)
    }

    fun setReviewBeforeSaveEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_REVIEW_BEFORE_SAVE, enabled)
            .apply()
    }
}
