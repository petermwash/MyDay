package com.nyoike.myday

import java.io.File
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.legacy.pipeline.createProjectEnvironment
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.messageCollector
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.KtSecondaryConstructor
import org.jetbrains.kotlin.psi.KtTreeVisitorVoid
import org.jetbrains.kotlin.psi.KtTypeAlias
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Enforces documentation on handwritten Kotlin across production, unit and device sources.
 *
 * The compiler's syntax tree recognizes private and local declarations even inside an
 * annotated function. Parsing needs no Android device and avoids false positives from
 * comments, string literals and anonymous callbacks. Constructor parameters are documented
 * in the owning type's KDoc and reviewed alongside the meaning of each comment.
 */
class KDocCoverageTest {
    /**
     * Builds one parser per run, confirms the check detects an undocumented private
     * helper and then reports every omission with its source location in one failure.
     * Always releases the compiler environment, even when the assertion fails.
     */
    @Test
    fun everyDeclarationHasDocumentation() {
        val disposable = Disposer.newDisposable()
        try {
            val environment = createProjectEnvironment(
                CompilerConfiguration().apply { messageCollector = MessageCollector.NONE },
                disposable, EnvironmentConfigFiles.JVM_CONFIG_FILES, MessageCollector.NONE,
            )
            val parser = KtPsiFactory(environment.project)
            assertEquals(
                listOf("fixture.kt:1 missing"),
                missingDocs(parser, "fixture.kt", "private fun missing() = Unit"),
            )
            val root = File("src")
            val files = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
            assertTrue("Expected Kotlin sources under ${root.absolutePath}", files.isNotEmpty())
            val omissions = files.flatMap { missingDocs(parser, it.path, it.readText()) }
            assertTrue("Missing KDoc:\n" + omissions.joinToString("\n"), omissions.isEmpty())
        } finally {
            Disposer.dispose(disposable)
        }
    }

    /**
     * Returns one diagnostic for each named declaration without substantive KDoc.
     *
     * @param parser Shared Kotlin parser owned by the test.
     * @param path File label used in diagnostics, including for in-memory fixtures.
     * @param source Raw Kotlin text. Local variables and implicit constructors are excluded.
     * @return Diagnostics in source order, with one-based line numbers.
     */
    private fun missingDocs(parser: KtPsiFactory, path: String, source: String): List<String> {
        val missing = mutableListOf<String>()
        val file = parser.createFile(File(path).name, source)
        file.accept(object : KtTreeVisitorVoid() {
            /** Descends into class bodies and functions so private and nested helpers count too. */
            override fun visitDeclaration(dcl: KtDeclaration) {
                val checked = when (dcl) {
                    is KtNamedFunction -> dcl.name != null
                    is KtClassOrObject -> dcl.name != null
                    is KtProperty -> !dcl.isLocal
                    is KtSecondaryConstructor, is KtTypeAlias -> true
                    else -> false
                }
                if (checked && dcl.docComment?.getDefaultSection()?.getContent().isNullOrBlank()) {
                    val line = source.take(dcl.textOffset).count { it == '\n' } + 1
                    missing += "$path:$line ${(dcl as? KtNamedDeclaration)?.name ?: "constructor"}"
                }
                super.visitDeclaration(dcl)
            }
        })
        return missing
    }
}
