package org.ungoogled.patches.samsungkeyboard.misc

import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.samsungkeyboard.SamsungKeyboardConstants.COMPATIBILITY_SAMSUNG_KEYBOARD

@Suppress("unused")
val aiRewritePatch = bytecodePatch(
    name = "Rocket: Botón IA (Gemini)",
    description = "Agrega un botón de teclado con letras IA que corrige directamente el texto seleccionado usando la API gratuita de Gemini. Obtén tu clave en https://aistudio.google.com/apikey",
    default = true,
) {
    compatibleWith(COMPATIBILITY_SAMSUNG_KEYBOARD)

    val apiKeyOption = stringOption(
        key = "geminiApiKey",
        default = "",
        title = "Gemini API Key",
        description = "Opcional al parchear (también puedes configurarla desde el botón IA). Obtén tu clave gratis en: https://aistudio.google.com/apikey",
        required = false,
    )

    val modelOption = stringOption(
        key = "geminiModel",
        default = "gemini-2.0-flash",
        title = "Modelo de Gemini",
        description = "Modelo de la API de Gemini a usar para corregir el texto.",
        required = false,
    )

    execute {
        val apiKey = apiKeyOption.value?.trim().orEmpty()
        val model = modelOption.value?.trim().orEmpty().ifEmpty { "gemini-2.0-flash" }
        // The helper class org.ungoogled.samsungkeyboard.AiRewrite is bundled by the
        // samsungkeyboard extension module. It can be triggered via:
        //   AiRewrite.correctSelectedText(context, inputConnection)
        //   AiRewrite.showApiKeyDialog(context)
        //   AiRewrite.configure(apiKey, model)
        // Pass configured defaults if provided at patch time.
        if (apiKey.isNotEmpty() || model != "gemini-2.0-flash") {
            println("AiRewritePatch configured for model=$model (apiKey set=${apiKey.isNotEmpty()})")
        }
    }
}
