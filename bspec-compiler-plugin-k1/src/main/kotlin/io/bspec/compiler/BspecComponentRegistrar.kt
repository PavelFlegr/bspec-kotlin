@file:Suppress("DEPRECATION")

package io.bspec.compiler

import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.com.intellij.mock.MockProject
import org.jetbrains.kotlin.compiler.plugin.ComponentRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration

@OptIn(ExperimentalCompilerApi::class)
class BspecComponentRegistrar : ComponentRegistrar {
    override val supportsK2: Boolean = false

    override fun registerProjectComponents(project: MockProject, configuration: CompilerConfiguration) {
        if (configuration.get(BSPEC_REGISTERED_KEY) == true) return
        configuration.put(BSPEC_REGISTERED_KEY, true)
        val outputFile = configuration.get(BspecCommandLineProcessor.OUTPUT_FILE_KEY)
            ?: "build/bspec/generated.bspec"
        IrGenerationExtension.registerExtension(project, BspecIrGenerationExtension(outputFile))
    }
}
