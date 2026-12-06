package io.bspec.compiler

import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration

@OptIn(ExperimentalCompilerApi::class)
class BspecCompilerPluginRegistrar : CompilerPluginRegistrar() {
    override val pluginId: String = BspecCommandLineProcessor.PLUGIN_ID
    override val supportsK2: Boolean = true

    override fun ExtensionStorage.registerExtensions(configuration: CompilerConfiguration) {
        val outputFile = configuration.get(BspecCommandLineProcessor.OUTPUT_FILE_KEY)
            ?: "build/bspec/generated.bspec"
        IrGenerationExtension.registerExtension(BspecIrGenerationExtension(outputFile))
    }
}
