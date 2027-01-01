// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

import io.airpilot.android.accessibility.UiElement
import kotlin.math.abs

internal object PostReaction {
    private val likeRequest = Regex(
        """^(?:(?:please|can you|could you|ممكن|لو سمحت|عايزك|اعمللي|اعمل|تعمل|حط|دوس|اضغط|على|لي)\s+)*(?:لايك|اللايك|إعجاب|اعجاب|like (?:the|this|that|my|his|her|their|a) (?:post|tweet|photo|video|comment))(?=\s|$|[.?!،؟])""",
        RegexOption.IGNORE_CASE,
    )

    fun requested(text: String): Boolean = likeRequest.containsMatchIn(text.trim().replace('أ', 'ا'))

    private val active = Regex("""^(?:unlike|liked|remove like|إلغاء الإعجاب|الغاء الاعجاب|إزالة الإعجاب|أعجبني بالفعل)(?:$|[,،. (])""", RegexOption.IGNORE_CASE)
    private val button = Regex("""^(?:like|like button|إعجاب|اعجاب|أعجبني|اعجبني|تسجيل الإعجاب)(?:$|[,،.(]| button$)""", RegexOption.IGNORE_CASE)
    private val ids = setOf("like", "like_button", "button_like", "favorite_button", "row_feed_button_like", "inline_favorite")

    fun isLike(el: UiElement): Boolean = el.clickable &&
        (button.containsMatchIn(el.label.trim()) || active.containsMatchIn(el.label.trim()) || el.resource in ids)

    fun isActive(el: UiElement): Boolean = isLike(el) &&
        (el.selected || el.checked == true || active.containsMatchIn(el.label.trim()))

    fun sameLocation(button: UiElement, candidate: UiElement): Boolean {
        val tolerance = ((button.bottom - button.top) / 2).coerceIn(12, 55)
        return abs(candidate.centerX - button.centerX) <= tolerance && abs(candidate.centerY - button.centerY) <= tolerance
    }

    // IDs get renumbered on every tree extraction. Do not accept another post's selected heart.
    fun verified(before: LiveScreen, button: UiElement, after: LiveScreen): Boolean {
        if (before.window < 0 || before.window != after.window || before.app != after.app) return false
        val same = after.elements.singleOrNull { isLike(it) && sameLocation(button, it) } ?: return false
        if (!isActive(same)) return false
        // A card can enclose the button, so its bottom is not a reliable boundary.
        // Matching two missing labels is never evidence of the same post.
        fun context(screen: LiveScreen) = screen.elements.filter {
            it.centerY < button.top && it.label.length >= 4 && it.label != it.resource &&
                !isLike(it) && !it.scrollable && !it.editable
        }.sortedByDescending { it.centerY }.take(2).map { it.label }
        val original = context(before)
        return original.isNotEmpty() && original == context(after)
    }
}
