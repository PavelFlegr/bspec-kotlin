package io.bspec.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilerPluginSupportPlugin
import org.jetbrains.kotlin.gradle.plugin.SubpluginArtifact
import org.jetbrains.kotlin.gradle.plugin.SubpluginOption

abstract class BspecExtension {
    abstract val outputFile: RegularFileProperty
    abstract val bspecBinary: Property<String>
    abstract val verifyOnCompile: Property<Boolean>
}

@DisableCachingByDefault(because = "Runs external bspec-rs SMT verification binary")
abstract class BspecCheckTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val specFile: RegularFileProperty

    @get:Input
    abstract val bspecBinary: Property<String>

    @TaskAction
    fun runCheck() {
        val spec = specFile.get().asFile
        if (!spec.exists()) {
            throw GradleException("bspec file not found at ${spec.absolutePath} — did compileKotlin run?")
        }
        val bin = bspecBinary.get()
        val pb = ProcessBuilder(bin, "check", spec.absolutePath)
            .redirectErrorStream(true)
        val proc = pb.start()
        val output = proc.inputStream.bufferedReader().readText()
        val code = proc.waitFor()
        logger.lifecycle(output.trimEnd())
        if (code != 0) {
            throw GradleException("bspec formal verification FAILED (exit $code) for ${spec.name}:\n$output")
        }
    }
}

class BspecGradlePlugin : KotlinCompilerPluginSupportPlugin {
    private var useK1Plugin: Boolean = false

    override fun apply(target: Project) {
        val ext = target.extensions.create("bspec", BspecExtension::class.java)
        ext.outputFile.convention(target.layout.buildDirectory.file("bspec/generated.bspec"))
        ext.bspecBinary.convention("bspec-rs")
        ext.verifyOnCompile.convention(true)

        useK1Plugin = detectKotlinVersion(target).startsWith("1.")

        val checkTask = target.tasks.register("bspecCheck", BspecCheckTask::class.java) { task ->
            task.group = "verification"
            task.description = "Runs bspec-rs formal SMT verification on the Kotlin-generated .bspec file"
            task.specFile.set(ext.outputFile)
            task.bspecBinary.set(ext.bspecBinary)
            task.dependsOn("compileKotlin")
        }

        target.afterEvaluate {
            useK1Plugin = detectKotlinVersion(target).startsWith("1.")
            target.tasks.findByName("check")?.dependsOn(checkTask)
            if (ext.verifyOnCompile.get()) {
                target.tasks.findByName("compileKotlin")?.finalizedBy(checkTask)
            }
        }
    }

    private fun detectKotlinVersion(project: Project): String {
        return runCatching {
            val cls = Class.forName("org.jetbrains.kotlin.gradle.plugin.KotlinPluginWrapperKt")
            cls.getMethod("getKotlinPluginVersion", Project::class.java).invoke(null, project) as? String
        }.getOrNull().orEmpty()
    }

    override fun isApplicable(kotlinCompilation: KotlinCompilation<*>): Boolean =
        kotlinCompilation.name == "main"

    override fun getCompilerPluginId(): String = "io.bspec.kotlin"

    override fun getPluginArtifact(): SubpluginArtifact = SubpluginArtifact(
        groupId = "io.bspec",
        artifactId = if (useK1Plugin) "bspec-compiler-plugin-k1" else "bspec-compiler-plugin",
        version = "0.1.0",
    )

    override fun applyToCompilation(
        kotlinCompilation: KotlinCompilation<*>,
    ): Provider<List<SubpluginOption>> {
        val project = kotlinCompilation.target.project
        val ext = project.extensions.getByType(BspecExtension::class.java)
        return ext.outputFile.map { file ->
            listOf(SubpluginOption(key = "outputFile", value = file.asFile.absolutePath))
        }
    }
}
