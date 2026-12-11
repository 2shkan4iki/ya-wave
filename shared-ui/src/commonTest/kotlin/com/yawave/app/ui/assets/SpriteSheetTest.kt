package com.yawave.app.ui.assets

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpriteSheetTest {

    @Test
    fun extractsSymbolWithDefsAndCssVariables() {
        val sampleSprite = """
            <svg xmlns="http://www.w3.org/2000/svg">
                <defs>
                    <linearGradient id="g1"><stop offset="0%" stop-color="#ff0"/></linearGradient>
                </defs>
                <symbol id="musicLogo" viewBox="0 0 24 24">
                    <rect fill="var(--ym-logo-color-primary-back)" width="24" height="24"/>
                    <path fill="currentColor" stroke="url(#g1)" d="M0 0h24v24H0z"/>
                </symbol>
            </svg>
        """.trimIndent()

        val sheet = SpriteSheet(sampleSprite)
        val svg = sheet.svgString(
            "musicLogo",
            mapOf(
                "--ym-logo-color-primary-back" to "transparent",
                "currentColor" to "#ff0",
            ),
        )
        assertNotNull(svg)
        assertTrue(svg.contains("""viewBox="0 0 24 24""""))
        assertTrue(svg.contains("""<defs><linearGradient id="g1">"""))
        assertTrue(svg.contains("""fill="transparent""""))
        assertTrue(svg.contains("""fill="#ff0""""))
        assertNull(sheet.svgString("nonexistent"))
    }

    @Test
    fun preservesSymbolFillNoneAndResolvesFallbackCssVars() {
        val sampleSprite = """
            <svg xmlns="http://www.w3.org/2000/svg">
                <symbol viewBox="0 0 24 24" fill="none" id="previous_xs">
                    <rect width="22" height="22" transform="translate(1 1)" />
                    <path d="M4 4h16v16H4z" fill="currentColor" />
                </symbol>
                <symbol viewBox="0 0 24 24" fill="none" id="logo_fallback">
                    <path fill="var(--ym-logo-color-primary-back, #ffdd00)" d="M0 0h24v24H0z"/>
                </symbol>
            </svg>
        """.trimIndent()

        val sheet = SpriteSheet(sampleSprite)
        val prevSvg = assertNotNull(sheet.svgString("previous_xs"))
        assertTrue(prevSvg.contains("""fill="none""""), "Expected <svg> to preserve fill=\"none\" from <symbol>: $prevSvg")

        val logoSvg = assertNotNull(sheet.svgString("logo_fallback"))
        assertTrue(logoSvg.contains("""fill="#ffdd00""""), "Expected fallback CSS var to resolve: $logoSvg")
    }

    @Test
    fun resolvesNestedParenthesesInCssVarFallbacks() {
        val sampleSprite = """
            <svg xmlns="http://www.w3.org/2000/svg">
                <symbol viewBox="0 0 24 24" fill="none" id="nested_var">
                    <path fill="var(--bg, rgba(255, 255, 255, 0.5))" stroke="var(--a, var(--b, #123456))" d="M0 0h24v24H0z"/>
                </symbol>
            </svg>
        """.trimIndent()

        val sheet = SpriteSheet(sampleSprite)
        val svg = assertNotNull(sheet.svgString("nested_var"))
        assertTrue(svg.contains("""fill="rgba(255, 255, 255, 0.5)""""), "Expected rgba fallback: $svg")
        assertTrue(svg.contains("""stroke="#123456""""), "Expected nested var fallback: $svg")

        val overridden = assertNotNull(sheet.svgString("nested_var", mapOf("--bg" to "#00ff00")))
        assertTrue(overridden.contains("""fill="#00ff00""""), "Expected explicit var override with nested fallback: $overridden")
    }
}
