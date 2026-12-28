package org.ungoogled.patches.samsungkeyboard.misc

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.samsungkeyboard.SamsungKeyboardConstants.COMPATIBILITY_SAMSUNG_KEYBOARD

private const val HONEYBOARD_SERVICE = "Lcom/samsung/android/honeyboard/service/HoneyBoardService;"
private const val AI_REWRITE = "Lorg/ungoogled/samsungkeyboard/AiRewrite;"

@Suppress("unused")
val aiRewritePatch = bytecodePatch(
    name = "Rocket: Botón IA (Gemini)",
    description = "Agrega un botón IA en la barra superior de Samsung Keyboard que corrige directamente el texto seleccionado usando la API gratuita de Gemini. Mantén pulsado IA para configurar la API Key (https://aistudio.google.com/apikey).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_SAMSUNG_KEYBOARD)
    extendWith(SAMSUNG_KEYBOARD_EXTENSION)

    val apiKeyOption = stringOption(
        key = "geminiApiKey",
        default = "",
        title = "Gemini API Key",
        description = "Opcional al parchear (también puedes configurarla manteniendo pulsado el botón IA). Obtén tu clave gratis en: https://aistudio.google.com/apikey",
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
        val apiKey = apiKeyOption.value?.trim().orEmpty().replace("\\", "\\\\").replace("\"", "\\\"")
        val model = modelOption.value?.trim().orEmpty().ifEmpty { "gemini-2.0-flash" }
            .replace("\\", "\\\\").replace("\"", "\\\"")

        val serviceClass = mutableClassDefBy(HONEYBOARD_SERVICE)
        val onStart = serviceClass.methods.firstOrNull {
            it.name == "onStartInputViewInternal" &&
                it.returnType == "V" &&
                it.parameterTypes == listOf("Landroid/view/inputmethod/EditorInfo;", "Z")
        } ?: throw PatchException("HoneyBoardService.onStartInputViewInternal(EditorInfo, boolean) not found")

        val hasGetInputView = serviceClass.methods.any {
            it.name == "getInputView" &&
                it.returnType == "Landroid/view/View;" &&
                it.parameterTypes == listOf("Z")
        }
        if (!hasGetInputView) {
            throw PatchException("HoneyBoardService.getInputView(boolean) not found")
        }

        val hasGetIc = serviceClass.methods.any {
            it.name == "getIc" &&
                it.returnType == "Lvf/a;" &&
                it.parameterTypes.isEmpty()
        }
        if (!hasGetIc) {
            throw PatchException("HoneyBoardService.getIc()Lvf/a; not found")
        }

        val configBlock = if (apiKey.isNotEmpty() || model != "gemini-2.0-flash") {
            """
                const-string v0, "$apiKey"
                const-string v1, "$model"
                invoke-static {v0, v1}, $AI_REWRITE->configure(Ljava/lang/String;Ljava/lang/String;)V
            """
        } else {
            ""
        }

        onStart.addInstructions(
            0,
            """
                $configBlock
                const/4 v0, 0x0
                invoke-virtual {p0, v0}, $HONEYBOARD_SERVICE->getInputView(Z)Landroid/view/View;
                move-result-object v0
                invoke-virtual {p0}, $HONEYBOARD_SERVICE->getIc()Lvf/a;
                move-result-object v1
                invoke-static {p0, v0, v1}, $AI_REWRITE->attachToInputView(Landroid/content/Context;Landroid/view/View;Landroid/view/inputmethod/InputConnection;)V
            """,
        )
    }
}
