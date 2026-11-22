package com.ipvio.stream

/**
 * Phone / foldable Search screen: field and chips stay at the top, results scroll below,
 * and a short window (cover or landscape) keeps one visible row of hits above the keyboard.
 */
object PhoneSearchLayout {
    const val SHORT_WINDOW_DP = 480f

    fun shortWindow(heightDp: Float): Boolean = heightDp < SHORT_WINDOW_DP

    fun compactField(shortWindow: Boolean): Boolean = shortWindow

    fun singleRowChips(shortWindow: Boolean): Boolean = shortWindow

    fun hideKeyboardOnResultsScroll(mobile: Boolean): Boolean = mobile
}
