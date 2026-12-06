package io.bspec.compiler

import org.jetbrains.kotlin.compiler.plugin.AbstractCliOption
import org.jetbrains.kotlin.compiler.plugin.CliOption
import org.jetbrains.kotlin.compiler.plugin.CommandLineProcessor
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.CompilerConfigurationKey

@OptIn(ExperimentalCompilerApi::class)
class BspecCommandLineProcessor : CommandLineProcessor {
    companion object {
        const val PLUGIN_ID = "io.bspec.kotlin"
        val OUTPUT_FILE_KEY = CompilerConfigurationKey<String>("bspec.outputFile")
    }

    override val pluginId: String = PLUGIN_ID

    override val pluginOptions: Collection<AbstractCliOption> = listOf(
        CliOption(
            optionName = "outputFile",
            valueDescription = "<path>",
            description = "Destination path for the generated .bspec file",
            required = false,
            allowMultipleOccurrences = false,
        )
    )

    override fun processOption(
        option: AbstractCliOption,
        value: String,
        configuration: CompilerConfiguration,
    ) {
        when (option.optionName) {
            "outputFile" -> configuration.put(OUTPUT_FILE_KEY, value)
        }
    }
}
