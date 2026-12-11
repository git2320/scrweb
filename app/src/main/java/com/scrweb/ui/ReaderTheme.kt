package com.scrweb.ui

import com.scrweb.data.ReaderThemeValue

/**
 * Reading themes are applied by injecting a tiny stylesheet into every saved
 * HTML page as it is served. No JavaScript is involved, so the reader stays
 * offline and script-free.
 */
object ReaderTheme {

    fun css(theme: String): String = when (theme) {
        ReaderThemeValue.LIGHT -> LIGHT_CSS
        ReaderThemeValue.SEPIA -> SEPIA_CSS
        ReaderThemeValue.DARK -> DARK_CSS
        else -> ""
    }

    private const val LIGHT_CSS = """
        html,body{background:#ffffff!important}
        body{color:#202124!important}
        a{color:#0b57d0!important}
    """

    private const val SEPIA_CSS = """
        html,body{background:#f4ecd8!important}
        body{color:#3a2e1f!important}
        a{color:#8a5a00!important}
        img,video{opacity:.95}
    """

    /**
     * Inverting the page and re-inverting media is the most reliable way to
     * darken arbitrary websites without knowing their own colour variables.
     */
    private const val DARK_CSS = """
        html{background:#ffffff!important;filter:invert(1) hue-rotate(180deg)}
        img,video,picture,svg,canvas{filter:invert(1) hue-rotate(180deg)!important}
    """
}
