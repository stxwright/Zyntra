package com.example.core.automation

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import java.util.Locale

/** Authored identifier, independent of Compose's test-tag namespace. */
val AutomationIdKey: SemanticsPropertyKey<String> =
    SemanticsPropertyKey("ZyntraAutomationId")

var SemanticsPropertyReceiver.automationId: String by AutomationIdKey

/**
 * Adds a stable, LLM-facing identifier while preserving any existing testTag.
 * Prefer this over relying on visible text for important controls.
 */
fun Modifier.automationId(id: String): Modifier =
    this.semantics { this.automationId = id }

/** Exposes selected state without changing the control's touch behaviour. */
fun Modifier.automationSelected(isSelected: Boolean): Modifier =
    this.semantics { this.selected = isSelected }

internal class IndexedSemanticsNode(
    val node: SemanticsNode,
    val id: String,
    val stable: Boolean,
    /** 0 = activity window; higher = later Compose popup/dialog windows (topmost). */
    val rootIndex: Int
)

/**
 * Read-only adapter around the real Compose semantics tree.
 *
 * All calls must run on the UI thread. The index is intentionally rebuilt for each snapshot:
 * it is cheap for ZYNTRA's small screens and guarantees that stale layout/tree references are
 * never reused across revisions.
 */
internal class SemanticsIndex(
    roots: List<SemanticsNode>,
    private val includeBounds: Boolean = false,
    /**
     * When the NavHost still composes the outgoing screen during a transition, only traverse
     * the active `screen.<name>` subtree. Dialogs/popups outside the NavHost remain visible.
     */
    private val focusScreenId: String? = null
) {
    private val entries = ArrayList<IndexedSemanticsNode>(96)
    private var derivedCounter = 0

    constructor(
        root: SemanticsNode?,
        includeBounds: Boolean = false,
        focusScreenId: String? = null
    ) : this(listOfNotNull(root), includeBounds, focusScreenId)

    init {
        roots.forEachIndexed { rootIndex, root -> traverse(root, rootIndex) }
    }

    val isAvailable: Boolean = roots.isNotEmpty()
    val rootBounds: androidx.compose.ui.geometry.Rect? = roots.firstOrNull()?.boundsInRoot

    /** Active UI: if a dialog/popup window is present, background screen elements are not targets. */
    private fun activeEntries(): List<IndexedSemanticsNode> {
        val topRoot = entries.maxOfOrNull { it.rootIndex } ?: 0
        return if (topRoot > 0) entries.filter { it.rootIndex == topRoot } else entries
    }

    fun matches(id: String): List<IndexedSemanticsNode> = activeEntries().filter { it.id == id }

    /** Includes the background screen; used only for screen-transition marker waits. */
    fun matchesAnywhere(id: String): List<IndexedSemanticsNode> = entries.filter { it.id == id }

    fun all(): List<IndexedSemanticsNode> = entries
    fun active(): List<IndexedSemanticsNode> = activeEntries()

    fun firstScrollable(): IndexedSemanticsNode? = activeEntries()
        .filter { it.node.config.getOrNull(SemanticsActions.ScrollBy) != null }
        .maxByOrNull { it.node.boundsInRoot.width * it.node.boundsInRoot.height }

    fun elements(maxElements: Int): Triple<List<UiElement>, Int, Boolean> {
        // Screen roots are useful for transition waits but are not actionable UI targets.
        // A modal dialog/popup becomes the active surface, so its confirm buttons are never
        // hidden by a dense underlying screen.
        val visible = activeEntries()
            .filterNot { it.id.startsWith("screen.") }
            .sortedByDescending { it.rootIndex }
        val total = visible.size
        val selected = visible.take(maxElements)
        return Triple(selected.map { toElement(it) }, total, total > maxElements)
    }

    fun toElement(entry: IndexedSemanticsNode): UiElement {
        val node = entry.node
        val config = node.config
        val actions = actionNames(node)
        val editable = config.getOrNull(SemanticsProperties.EditableText)
        val toggle = config.getOrNull(SemanticsProperties.ToggleableState)
        val progress = config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
        val role = config.getOrNull(SemanticsProperties.Role)?.toString()?.lowercase(Locale.US)
        val kind = when {
            entry.id.startsWith("screen.") -> "screen"
            entry.id.endsWith(".canvas") || entry.id.endsWith(".padGrid") -> "canvas"
            editable != null -> "textField"
            toggle != null -> "switch"
            role == "tab" -> "tab"
            role == "button" -> "button"
            progress != null -> "slider"
            config.getOrNull(SemanticsActions.ScrollBy) != null -> "scroll"
            actions.contains("tap") -> "clickable"
            else -> "unknown"
        }
        val label = if (entry.id.startsWith("screen.")) null else labelOf(node)
        val value = when {
            editable != null -> editable.text
            progress != null -> progress.current.toString()
            toggle != null -> toggle.name.lowercase(Locale.US)
            else -> null
        }
        return UiElement(
            id = entry.id,
            kind = kind,
            label = label,
            role = role,
            enabled = isEnabled(node),
            selected = config.getOrNull(SemanticsProperties.Selected),
            checked = toggle?.let { it == androidx.compose.ui.state.ToggleableState.On },
            value = value,
            actions = actions,
            stable = entry.stable,
            bounds = if (includeBounds) {
                node.boundsInRoot.let { "${it.left.toInt()},${it.top.toInt()},${it.right.toInt()},${it.bottom.toInt()}" }
            } else null
        )
    }

    private fun traverse(node: SemanticsNode, rootIndex: Int) {
        val authored = node.config.getOrNull(AutomationIdKey)
            ?: node.config.getOrNull(SemanticsProperties.TestTag)
        if (authored != null && authored.startsWith("screen.") && focusScreenId != null && authored != focusScreenId) {
            return
        }
        if (shouldInclude(node)) {
            val id = idOf(node)
            entries.add(IndexedSemanticsNode(node, id.id, id.stable, rootIndex))
        }
        for (child in node.children) traverse(child, rootIndex)
    }

    private fun shouldInclude(node: SemanticsNode): Boolean {
        val config = node.config
        val authored = config.getOrNull(AutomationIdKey) != null ||
            config.getOrNull(SemanticsProperties.TestTag) != null
        if (authored) return true
        if (config.getOrNull(SemanticsActions.OnClick) != null) return true
        // Long-press-only semantics are usually tooltip wrappers and are not useful targets.
        if (config.getOrNull(SemanticsActions.SetText) != null) return true
        if (config.getOrNull(SemanticsProperties.EditableText) != null) return true
        if (config.getOrNull(SemanticsActions.ScrollBy) != null) return true
        if (config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null) return true
        if (config.getOrNull(SemanticsProperties.ToggleableState) != null) return true
        return when (config.getOrNull(SemanticsProperties.Role)) {
            androidx.compose.ui.semantics.Role.Button,
            androidx.compose.ui.semantics.Role.Tab,
            androidx.compose.ui.semantics.Role.Switch,
            androidx.compose.ui.semantics.Role.Checkbox,
            androidx.compose.ui.semantics.Role.RadioButton,
            androidx.compose.ui.semantics.Role.DropdownList -> true
            else -> false
        }
    }

    private data class StampedId(val id: String, val stable: Boolean)

    private fun idOf(node: SemanticsNode): StampedId {
        node.config.getOrNull(AutomationIdKey)?.takeIf { it.isNotBlank() }?.let {
            return StampedId(it, true)
        }
        node.config.getOrNull(SemanticsProperties.TestTag)?.takeIf { it.isNotBlank() }?.let {
            return StampedId(it, true)
        }
        derivedCounter++
        val role = node.config.getOrNull(SemanticsProperties.Role)?.toString()?.lowercase(Locale.US) ?: "element"
        val label = labelOf(node)?.lowercase(Locale.US)?.replace(Regex("[^a-z0-9]+"), "_")?.trim('_')
        val suffix = label?.take(32)?.takeIf { it.isNotEmpty() } ?: "node"
        return StampedId("auto:$role:$suffix:$derivedCounter", false)
    }
}

internal object SemanticsInspector {

    fun readRoot(activity: Activity?): SemanticsNode? = readRoots(activity).firstOrNull()

    /**
     * Collect every Compose semantics root: the activity decor plus Compose dialogs/popups
     * that live in their own WindowManager windows.
     */
    fun readRoots(activity: Activity?): List<SemanticsNode> {
        val composeViews = LinkedHashSet<View>()
        activity?.window?.decorView?.let { collectComposeViews(it, composeViews) }
        collectWindowManagerComposeViews(composeViews)
        return composeViews.mapNotNull { semanticsRootOf(it) }.distinctBy { System.identityHashCode(it) }
    }

    private fun collectComposeViews(view: View, out: MutableSet<View>) {
        if (view.javaClass.name == "androidx.compose.ui.platform.AndroidComposeView") {
            out.add(view)
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) collectComposeViews(view.getChildAt(i), out)
        }
    }

    /**
     * Compose Dialog/DropdownMenu use their own windows, so they are not descendants of the
     * activity decor. WindowManagerGlobal.mViews is a hidden but stable-enough reflective hook
     * for debug automation; failure is non-fatal and simply limits inspection to the main window.
     */
    private fun collectWindowManagerComposeViews(out: MutableSet<View>) {
        try {
            val cls = Class.forName("android.view.WindowManagerGlobal")
            val instance = cls.getMethod("getInstance").invoke(null)
            val field = cls.getDeclaredField("mViews").apply { isAccessible = true }
            val views = field.get(instance) as? List<*> ?: return
            for (view in views) {
                if (view is View) collectComposeViews(view, out)
            }
        } catch (_: Throwable) {
            // Non-fatal: inspect the main window only.
        }
    }

    private fun semanticsRootOf(composeView: View): SemanticsNode? = runCatching {
        val owner = getSemanticsOwner(composeView)
        val rootGetter = owner.javaClass.methods.firstOrNull {
            it.parameterCount == 0 && it.name == "getRootSemanticsNode"
        }
        rootGetter?.invoke(owner) as? SemanticsNode
    }.getOrNull()

    /**
     * AndroidComposeView is internal in some Compose releases. Reflection keeps this layer
     * source-compatible while all tree traversal still uses the public SemanticsNode API.
     */
    private fun getSemanticsOwner(view: View): Any {
        val method = view.javaClass.methods.firstOrNull {
            it.parameterCount == 0 && it.name.startsWith("getSemanticsOwner")
        } ?: error("Compose semantics owner is unavailable")
        return method.invoke(view) ?: error("Compose semantics owner is null")
    }
}

internal fun isEnabled(node: SemanticsNode): Boolean {
    val disabled = node.config.getOrNull(SemanticsProperties.Disabled) != null
    return !disabled
}

internal fun actionNames(node: SemanticsNode): List<String> {
    val config = node.config
    val out = ArrayList<String>(5)
    if (config.getOrNull(SemanticsActions.OnClick) != null) out.add("tap")
    if (config.getOrNull(SemanticsActions.OnLongClick) != null) out.add("longPress")
    if (config.getOrNull(SemanticsActions.SetText) != null) out.add("setText")
    if (config.getOrNull(SemanticsActions.ScrollBy) != null) out.add("scroll")
    if (config.getOrNull(SemanticsActions.ScrollToIndex) != null) out.add("scrollToIndex")
    if (config.getOrNull(SemanticsActions.SetProgress) != null) out.add("setProgress")
    if (config.getOrNull(SemanticsActions.RequestFocus) != null) out.add("focus")
    if (config.getOrNull(SemanticsActions.Dismiss) != null) out.add("dismiss")
    if (config.getOrNull(SemanticsActions.OnImeAction) != null) out.add("imeAction")
    config.getOrNull(SemanticsActions.CustomActions)?.forEach {
        out.add(it.label.lowercase(Locale.US))
    }
    return out
}

internal fun labelOf(node: SemanticsNode): String? {
    val config = node.config
    val parts = ArrayList<String>(4)
    config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { parts.add(it) }
    config.getOrNull(SemanticsProperties.Text)?.forEach { parts.add(it.text) }
    val edit = config.getOrNull(SemanticsProperties.EditableText)?.text
    if (!edit.isNullOrBlank()) parts.add(edit)
    if (parts.isEmpty()) collectChildText(node, parts, depth = 0)
    return parts.map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .joinToString(" ")
        .take(160)
        .ifBlank { null }
}

private fun collectChildText(node: SemanticsNode, out: MutableList<String>, depth: Int) {
    if (depth > 3 || out.size >= 4) return
    for (child in node.children) {
        child.config.getOrNull(SemanticsProperties.Text)?.forEach { out.add(it.text) }
        child.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { out.add(it) }
        if (out.isEmpty()) collectChildText(child, out, depth + 1)
    }
}

internal fun setTextAction(node: SemanticsNode, text: String, submit: Boolean): Boolean {
    val setter = node.config.getOrNull(SemanticsActions.SetText) ?: return false
    val applied = setter.action?.invoke(AnnotatedString(text)) ?: false
    if (!applied) return false
    if (submit) {
        node.config.getOrNull(SemanticsActions.OnImeAction)?.action?.invoke()
    }
    return true
}
