package io.github.lantercx.gpssimulator

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static guardrail ensuring the codebase, AndroidManifest, and resources never introduce
 * official Android test-provider / developer-option mock location APIs or permissions.
 */
class NoOfficialMockApiStaticTest {

    @Test
    fun mainSourcesAndManifestContainZeroForbiddenMockApis() {
        val forbiddenTokens = listOf(
            listOf("add", "Test", "Provider").joinToString(""),
            listOf("set", "Test", "Provider", "Location").joinToString(""),
            listOf("ACCESS", "_", "MOCK", "_", "LOCATION").joinToString(""),
            listOf("android", ":", "mock", "_", "location").joinToString(""),
            listOf("选择模拟位置", "信息应用").joinToString("")
        )

        val candidates = listOf(File("src/main"), File("app/src/main"))
        val mainDir = candidates.firstOrNull { it.exists() && it.isDirectory }
            ?: error("Unable to locate app/src/main directory from ${File(".").absolutePath}")

        val violations = mutableListOf<String>()
        mainDir.walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "java", "xml") }
            .forEach { file ->
                val content = file.readText(Charsets.UTF_8)
                forbiddenTokens.forEach { token ->
                    if (content.contains(token)) {
                        violations.add("${file.path} contains forbidden token '$token'")
                    }
                }
            }

        assertTrue(
            "Forbidden official mock API references found:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }
}
