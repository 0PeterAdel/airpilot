// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * Strongly-typed device actions emitted by either Smart Vision models
 * (structured JSON) or Gemini Live tool calls.
 */
sealed class AgentAction {
    abstract val typeName: String

    data class OpenApp(val query: String) : AgentAction() {
        override val typeName = "open_app"
    }

    data class ListApps(val filter: String = "") : AgentAction() {
        override val typeName = "list_installed_apps"
    }

    data class OpenSettings(val section: String = "settings") : AgentAction() {
        override val typeName = "open_settings"
    }

    data class WebSearch(val query: String) : AgentAction() {
        override val typeName = "web_search"
    }

    data class OpenUrl(val url: String) : AgentAction() {
        override val typeName = "open_url"
    }

    data class FindAndTap(val label: String, val longPress: Boolean = false) : AgentAction() {
        override val typeName = "find_and_tap"
    }

    data class TapElement(val elementId: Int) : AgentAction() {
        override val typeName = "tap_element"
    }

    data class TapPoint(val normX: Double, val normY: Double, val longPress: Boolean = false) : AgentAction() {
        override val typeName = if (longPress) "long_press" else "tap"
    }

    data class Swipe(
        val fromX: Double,
        val fromY: Double,
        val toX: Double,
        val toY: Double,
        val durationMs: Long = 240L,
    ) : AgentAction() {
        override val typeName = "swipe"
    }

    data class TypeText(val text: String, val pressEnter: Boolean = false) : AgentAction() {
        override val typeName = "type_text"
    }

    data class PressKey(val key: String) : AgentAction() {
        override val typeName = when (key.lowercase()) {
            "back" -> "press_back"
            "home" -> "press_home"
            "app_drawer", "spotlight" -> "open_app_drawer"
            else -> "press_key"
        }
    }

    data class Highlight(val normX: Double, val normY: Double, val label: String = "") : AgentAction() {
        override val typeName = "highlight"
    }

    data class ShowAnswer(val title: String, val text: String) : AgentAction() {
        override val typeName = "show_answer"
    }

    data class Wait(val ms: Long) : AgentAction() {
        override val typeName = "wait"
    }

    data class Say(val message: String) : AgentAction() {
        override val typeName = "say"
    }

    data class Done(val summary: String) : AgentAction() {
        override val typeName = "done"
    }
}

data class AgentPlan(
    val thought: String = "",
    val actions: List<AgentAction>,
)

/**
 * Parses model replies (raw JSON, Markdown-fenced JSON, or Gemini Live function calls)
 * into validated [AgentAction] objects.
 */
object ActionParser {
    private const val MAX_ACTIONS_PER_TURN = 6

    fun parsePlanJson(raw: String): AgentPlan {
        val cleaned = extractJsonObject(raw)
        val obj = JSONObject(cleaned)
        val thought = obj.optString("thought", "").trim()
        val list = mutableListOf<AgentAction>()

        val actionsArray = obj.optJSONArray("actions")
        if (actionsArray != null) {
            val count = minOf(actionsArray.length(), MAX_ACTIONS_PER_TURN)
            for (i in 0 until count) {
                val item = actionsArray.optJSONObject(i) ?: continue
                parseSingleObject(item)?.let(list::add)
            }
        } else if (obj.has("action") || obj.has("type")) {
            parseSingleObject(obj)?.let(list::add)
        }
        return AgentPlan(thought = thought, actions = list)
    }

    fun parseToolCall(name: String, args: JSONObject): AgentAction? {
        val obj = JSONObject(args.toString())
        obj.put("action", name)
        return parseSingleObject(obj)
    }

    fun parseSingleObject(obj: JSONObject): AgentAction? {
        val kind = (obj.optString("action").ifBlank { obj.optString("type") }).trim().lowercase()
        return when (kind) {
            "open_app", "launch_app" -> {
                val q = obj.optString("query", obj.optString("name", obj.optString("app", ""))).trim()
                if (q.isNotEmpty()) AgentAction.OpenApp(q) else null
            }
            "list_installed_apps", "list_apps" -> {
                AgentAction.ListApps(obj.optString("filter", obj.optString("query", "")).trim())
            }
            "open_settings" -> {
                val section = obj.optString("section", "settings").trim().ifEmpty { "settings" }
                AgentAction.OpenSettings(section)
            }
            "web_search", "search_web" -> {
                val q = obj.optString("query", obj.optString("text", "")).trim()
                if (q.isNotEmpty()) AgentAction.WebSearch(q) else null
            }
            "open_url", "open_link" -> {
                val u = obj.optString("url", "").trim()
                if (u.isNotEmpty()) AgentAction.OpenUrl(u) else null
            }
            "find_and_tap", "tap_text" -> {
                val label = obj.optString("label", obj.optString("text", "")).trim()
                if (label.isNotEmpty()) {
                    AgentAction.FindAndTap(label, longPress = obj.optBoolean("long_press", false))
                } else null
            }
            "tap_element", "click_element" -> {
                val id = obj.optInt("element_id", obj.optInt("id", -1))
                if (id > 0) AgentAction.TapElement(id) else null
            }
            "tap", "click" -> {
                val x = obj.optDouble("x", Double.NaN)
                val y = obj.optDouble("y", Double.NaN)
                if (x.isFinite() && y.isFinite()) {
                    AgentAction.TapPoint(x, y, longPress = obj.optBoolean("long_press", false))
                } else null
            }
            "long_press" -> {
                val x = obj.optDouble("x", Double.NaN)
                val y = obj.optDouble("y", Double.NaN)
                if (x.isFinite() && y.isFinite()) AgentAction.TapPoint(x, y, longPress = true) else null
            }
            "swipe", "drag" -> {
                val fx = obj.optDouble("from_x", obj.optDouble("x1", Double.NaN))
                val fy = obj.optDouble("from_y", obj.optDouble("y1", Double.NaN))
                val tx = obj.optDouble("to_x", obj.optDouble("x2", Double.NaN))
                val ty = obj.optDouble("to_y", obj.optDouble("y2", Double.NaN))
                val dur = obj.optLong("duration_ms", 240L).coerceIn(80L, 1200L)
                if (fx.isFinite() && fy.isFinite() && tx.isFinite() && ty.isFinite()) {
                    AgentAction.Swipe(fx, fy, tx, ty, dur)
                } else null
            }
            "scroll" -> {
                val dir = obj.optString("direction", "down").trim().lowercase()
                when (dir) {
                    "down" -> AgentAction.Swipe(500.0, 740.0, 500.0, 260.0, 220L)
                    "up" -> AgentAction.Swipe(500.0, 260.0, 500.0, 740.0, 220L)
                    "left" -> AgentAction.Swipe(800.0, 500.0, 200.0, 500.0, 200L)
                    "right" -> AgentAction.Swipe(200.0, 500.0, 800.0, 500.0, 200L)
                    else -> null
                }
            }
            "type_text", "type" -> {
                val text = obj.optString("text", "")
                if (text.isNotEmpty()) {
                    AgentAction.TypeText(text, pressEnter = obj.optBoolean("press_enter", false))
                } else null
            }
            "press_back", "back" -> AgentAction.PressKey("back")
            "press_home", "home" -> AgentAction.PressKey("home")
            "open_app_drawer", "app_drawer", "spotlight" -> AgentAction.PressKey("app_drawer")
            "press_key", "key" -> {
                val key = obj.optString("key", "").trim()
                if (key.isNotEmpty()) AgentAction.PressKey(key) else null
            }
            "highlight", "draw" -> {
                val x = obj.optDouble("x", Double.NaN)
                val y = obj.optDouble("y", Double.NaN)
                if (x.isFinite() && y.isFinite()) {
                    AgentAction.Highlight(x, y, obj.optString("label", "").trim())
                } else null
            }
            "show_answer", "answer_card" -> {
                val text = obj.optString("text", obj.optString("message", "")).trim()
                val title = obj.optString("title", "").trim()
                if (text.isNotEmpty()) AgentAction.ShowAnswer(title, text) else null
            }
            "wait", "sleep" -> AgentAction.Wait(obj.optLong("ms", 500L).coerceIn(100L, 5000L))
            "say", "speak" -> {
                val msg = obj.optString("message", obj.optString("text", "")).trim()
                if (msg.isNotEmpty()) AgentAction.Say(msg) else null
            }
            "done", "finish" -> AgentAction.Done(obj.optString("summary", "Done").trim().ifEmpty { "Done" })
            else -> null
        }
    }

    internal fun extractJsonObject(raw: String): String {
        val trimmed = raw.trim()
        val unfenced = if (trimmed.startsWith("```")) {
            trimmed.removePrefix("```json").removePrefix("```JSON").removePrefix("```")
                .removeSuffix("```").trim()
        } else {
            trimmed
        }
        val start = unfenced.indexOf('{')
        val end = unfenced.lastIndexOf('}')
        if (start >= 0 && end > start) {
            return unfenced.substring(start, end + 1)
        }
        throw IllegalArgumentException("Model did not return a JSON object")
    }

    fun liveToolDeclarations(): JSONArray = JSONArray().apply {
        put(tool("open_app", "Launch an installed Android app directly by English or Arabic name (e.g. 'WhatsApp', 'واتساب', 'YouTube', 'يوتيوب', 'Settings'). ALWAYS prefer this over swiping home screens.", mapOf("query" to prop("string", "App name in English or Arabic")), listOf("query")))
        put(tool("list_installed_apps", "List installed launcher apps (optionally filtered by keyword) when unsure of an app's exact name.", mapOf("filter" to prop("string", "Optional keyword filter")), emptyList()))
        put(tool("open_settings", "Jump directly to an Android Settings page (wifi, bluetooth, battery, display, sound, alarms, apps, location, notifications, storage, language, network, airplane, or settings).", mapOf("section" to prop("string", "Settings section name in English or Arabic")), listOf("section")))
        put(tool("web_search", "Open a Google web search directly in the browser for a query.", mapOf("query" to prop("string", "Search query")), listOf("query")))
        put(tool("open_url", "Open an https:// or http:// web URL directly in the browser.", mapOf("url" to prop("string", "Web URL starting with https:// or http://")), listOf("url")))
        put(tool("find_and_tap", "Find a visible UI element by its text/label (Arabic or English) in the live Accessibility tree and tap its exact center.", mapOf("label" to prop("string", "Visible button/control label"), "long_press" to prop("boolean", "True for long press")), listOf("label")))
        put(tool("tap_element", "Tap an interactive UI element by its #id from the latest UI tree (most accurate).", mapOf("element_id" to prop("integer", "Element #id")), listOf("element_id")))
        put(tool("tap", "Tap a coordinate on a 0..1000 normalized screen grid (0,0 top-left; 1000,1000 bottom-right).", mapOf("x" to prop("number", "0..1000 X"), "y" to prop("number", "0..1000 Y"), "long_press" to prop("boolean", "True for long press")), listOf("x", "y")))
        put(tool("swipe", "Swipe or drag across the screen on a 0..1000 grid.", mapOf("from_x" to prop("number", "Start X"), "from_y" to prop("number", "Start Y"), "to_x" to prop("number", "End X"), "to_y" to prop("number", "End Y")), listOf("from_x", "from_y", "to_x", "to_y")))
        put(tool("scroll", "Scroll the screen in a direction.", mapOf("direction" to prop("string", "down, up, left, or right")), listOf("direction")))
        put(tool("type_text", "Type text into the currently focused input field.", mapOf("text" to prop("string", "Text to insert"), "press_enter" to prop("boolean", "Submit/Enter after typing")), listOf("text")))
        put(tool("press_back", "Press Android system Back.", emptyMap(), emptyList()))
        put(tool("press_home", "Return to Android Home screen.", emptyMap(), emptyList()))
        put(tool("open_app_drawer", "Open the phone's app drawer.", emptyMap(), emptyList()))
        put(tool("highlight", "Draw a temporary visual highlight circle on screen without tapping.", mapOf("x" to prop("number", "0..1000 X"), "y" to prop("number", "0..1000 Y"), "label" to prop("string", "Optional short label")), listOf("x", "y")))
        put(tool("show_answer", "Display a clear answer on screen (in the floating Answer Card if enabled, or status banner) for quick questions, translations, or summaries.", mapOf("title" to prop("string", "Short title"), "text" to prop("string", "Answer body")), listOf("text")))
        put(tool("say", "Show a brief status banner message on screen.", mapOf("message" to prop("string", "Short message")), listOf("message")))
    }

    private fun prop(type: String, description: String) = JSONObject()
        .put("type", type)
        .put("description", description)

    private fun tool(
        name: String,
        description: String,
        properties: Map<String, JSONObject>,
        required: List<String>,
    ): JSONObject {
        val params = JSONObject().put("type", "OBJECT")
        if (properties.isNotEmpty()) {
            val propsObj = JSONObject()
            properties.forEach { (k, v) -> propsObj.put(k, v) }
            params.put("properties", propsObj)
        }
        if (required.isNotEmpty()) {
            params.put("required", JSONArray(required))
        }
        return JSONObject()
            .put("name", name)
            .put("description", description)
            .put("parameters", params)
    }
}
