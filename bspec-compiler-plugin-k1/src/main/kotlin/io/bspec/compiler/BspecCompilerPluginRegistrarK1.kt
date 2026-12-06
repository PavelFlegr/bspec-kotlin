package io.bspec.compiler

import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.CompilerConfigurationKey

internal val BSPEC_REGISTERED_KEY = CompilerConfigurationKey<Boolean>("bspec.k1.registered")

@OptIn(ExperimentalCompilerApi::class)
class BspecCompilerPluginRegistrarK1 : CompilerPluginRegistrar() {
    override val supportsK2: Boolean = false

    override fun ExtensionStorage.registerExtensions(configuration: CompilerConfiguration) {
        if (configuration.get(BSPEC_REGISTERED_KEY) == true) return
        configuration.put(BSPEC_REGISTERED_KEY, true)
        val outputFile = configuration.get(BspecCommandLineProcessor.OUTPUT_FILE_KEY)
            ?: "build/bspec/generated.bspec"
        IrGenerationExtension.registerExtension(BspecIrGenerationExtension(outputFile))
    }
}
