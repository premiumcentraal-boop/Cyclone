package com.cyclone.mobile

/**
 * TalkBack-oriented role inference and host folding for accessibility snapshots.
 * Pure functions so JVM unit tests can cover Clock tabs, Files rows, and Calculator digits.
 */
object AccessibilityRoles {
    private val TAB_CLASS = Regex("(?:^|[.$])(tablayout|tabview|tabwidget|tabitem|tabrow|tab)(?:$|[.$])", RegexOption.IGNORE_CASE)
    private val TAB_BAR_CLASS = Regex("tablayout|tabwidget|tabrow|tabbar", RegexOption.IGNORE_CASE)
    private val ROW_CLASS = Regex("preference|listitem|recyclerview|listview", RegexOption.IGNORE_CASE)
    private val HOST_ROLES = setOf("button", "tab", "row", "textbox", "switch", "checkbox")
    private val DATE_OR_SIZE = Regex(
        """(?i)(?:^(?:mon|tue|wed|thu|fri|sat|sun)\b|\b(?:jan|feb|mar|apr|may|jun|jul|aug|sept?|oct|nov|dec)\b|""" +
            """\d+[.,]?\d*\s*(?:mb|gb|kb|bytes)\b|\b\d+\s+(?:days?|hours?|minutes?|weeks?)\s+ago\b)""",
    )
    private val FILENAME = Regex("""(?i)[\w.-]+\.(apk|zip|pdf|png|jpe?g|txt|mp4|csv|json|html|bin)\b""")

    fun inferRole(
        className: String,
        clickable: Boolean = false,
        editable: Boolean = false,
        checkable: Boolean = false,
        scrollable: Boolean = false,
        selected: Boolean = false,
        text: String = "",
        contentDescription: String = "",
        resourceId: String = "",
        parentClassName: String = "",
        actions: List<String> = emptyList(),
    ): String {
        val cls = className.lowercase()
        val parentCls = parentClassName.lowercase()
        val resource = resourceId.lowercase()
        if (editable || "edittext" in cls) return "textbox"
        if (isTab(cls, resource, parentCls, selected, clickable)) return "tab"
        if ("checkbox" in cls || checkable) return "checkbox"
        if ("switch" in cls) return "switch"
        if (isRow(cls, resource, parentCls)) return "row"
        val labeled = text.isNotBlank() || contentDescription.isNotBlank()
        val canClick = clickable || "ACTION_CLICK" in actions
        if ("button" in cls || (canClick && labeled)) return "button"
        // Busy indicators are evidence for the settle controller ("still loading"), never an action target.
        if ("progressbar" in cls || "progressindicator" in cls) return "progress"
        if ("image" in cls) return "image"
        if (scrollable) return "scroll_container"
        if ("textview" in cls) return "text"
        return "generic"
    }

    fun isTab(
        className: String,
        resourceId: String = "",
        parentClassName: String = "",
        selected: Boolean = false,
        clickable: Boolean = false,
    ): Boolean {
        val cls = className.lowercase()
        if (cls.contains("table") || cls.contains("tablet")) return false
        if (TAB_CLASS.containsMatchIn(cls)) return true
        if (resourceId.lowercase().contains("tab") && !resourceId.lowercase().contains("table")) return true
        val inTabBar = TAB_BAR_CLASS.containsMatchIn(parentClassName)
        return inTabBar && (selected || clickable || className.contains("TextView", ignoreCase = true))
    }

    fun isRow(className: String, resourceId: String = "", parentClassName: String = ""): Boolean {
        return ROW_CLASS.containsMatchIn(className) ||
            ROW_CLASS.containsMatchIn(resourceId) ||
            ROW_CLASS.containsMatchIn(parentClassName)
    }

    fun isHostRole(role: String): Boolean = role.lowercase() in HOST_ROLES

    fun isActivatable(clickable: Boolean, actions: List<String>): Boolean =
        clickable || "ACTION_CLICK" in actions || "ACTION_SELECT" in actions

    fun isStrongActivatable(clickable: Boolean, actions: List<String>): Boolean =
        "ACTION_CLICK" in actions || "ACTION_SELECT" in actions

    fun shouldPreferActivatableRelative(chosen: UiNodeSnapshot): Boolean {
        val role = chosen.role.lowercase()
        if (role == "generic" || role.isBlank()) return true
        if (!isStrongActivatable(chosen.clickable, chosen.actions) && !chosen.editable) return true
        return false
    }

    fun resolveActivationTarget(nodes: List<UiNodeSnapshot>, chosen: UiNodeSnapshot): UiNodeSnapshot {
        if (nodes.isEmpty()) return chosen
        val byId = nodes.associateBy { it.id }
        if (chosen.role.equals("generic", ignoreCase = true) || chosen.role.isBlank()) {
            firstStrongRelative(chosen, byId)?.let { return it }
            val parent = chosen.parentId?.let(byId::get)
            if (parent != null) {
                firstStrongRelative(parent, byId)?.let { if (it.id != chosen.id) return it }
            }
        }
        if (isStrongActivatable(chosen.clickable, chosen.actions) || chosen.editable) return chosen
        var parentId = chosen.parentId
        repeat(6) {
            val parent = parentId?.let(byId::get) ?: return chosen
            if (parent.role.equals("generic", ignoreCase = true) || parent.role.isBlank()) {
                firstStrongRelative(parent, byId)?.let { return it }
            }
            if (isStrongActivatable(parent.clickable, parent.actions) || parent.editable || isHostRole(parent.role)) {
                return parent
            }
            parentId = parent.parentId
        }
        return chosen
    }

    internal fun firstStrongRelative(host: UiNodeSnapshot, byId: Map<String, UiNodeSnapshot>): UiNodeSnapshot? {
        val children = host.childIds.mapNotNull(byId::get)
        val buttons = children.filter { it.role.equals("button", ignoreCase = true) && isStrongActivatable(it.clickable, it.actions) }
        if (buttons.isNotEmpty()) return buttons.first()
        val strong = children.filter { isStrongActivatable(it.clickable, it.actions) }
        if (strong.isNotEmpty()) return strong.first()
        for (child in children) {
            firstStrongRelative(child, byId)?.let { return it }
        }
        return null
    }

    private fun deferGenericHost(parent: UiNodeSnapshot, relative: UiNodeSnapshot): Boolean {
        if (!isStrongActivatable(relative.clickable, relative.actions)) return false
        // A passive layout is not an activation host. Its headings, descriptions and selected-tab
        // labels belong to that content, never to an arbitrary actionable sibling below it.
        if (!isActivatable(parent.clickable, parent.actions)) return false
        if (isRow(parent.className, parent.resourceId)) return false
        if (isHostRole(parent.role)) return false
        return parent.role.equals("generic", ignoreCase = true) || parent.role.isBlank()
    }

    fun preferClickableAncestor(role: String, nodeClickable: Boolean, actions: List<String>): Boolean {
        val roleName = role.lowercase()
        if (roleName in setOf("text", "image")) return true
        if (!isActivatable(nodeClickable, actions)) return true
        return roleName == "generic"
    }

    fun isPublishedInteractive(
        visibleToUser: Boolean,
        interactive: Boolean,
        boundsWidth: Int,
        boundsHeight: Int,
    ): Boolean {
        if (visibleToUser) return true
        return interactive && boundsWidth > 0 && boundsHeight > 0
    }

    /**
     * A row is called what a person calls it: its words as they stand on the screen, so the title before its
     * explanation. Only a file name goes first, and a date or a size never leads. (The longest words used to lead,
     * which named every settings row after its small print.)
     */
    fun joinHostLabels(parts: List<String>): String =
        parts.map { it.trim() }.filter { it.isNotBlank() }.distinct().sortedByDescending(::hostLabelScore).joinToString(" ")

    internal fun hostLabelScore(label: String): Int {
        val t = label.trim()
        var score = 0
        if (FILENAME.containsMatchIn(t)) score += 1000
        if (DATE_OR_SIZE.containsMatchIn(t)) score -= 500
        return score
    }

    /**
     * [foldTalkBackHosts] in the list itself. With nothing to fold that function hands back the list it was given; whoever
     * then emptied the list to fill it with the answer was left with nothing. A page with a search box and two buttons was
     * read as an empty page for as long as it was open.
     */
    fun foldInto(nodes: MutableList<UiNodeSnapshot>) {
        val folded = foldTalkBackHosts(nodes)
        if (folded === nodes) return
        nodes.clear()
        nodes.addAll(folded)
    }

    /**
     * The open one of a row of tabs, with its words. It is the one that can't be pressed, so nothing gave it a name and it was left
     * out: the first tab that could be pressed then named the page, which is always a tab that is NOT open. Beside it stand others
     * of the same height that can be pressed; with two chosen ones it is a selection and no row of tabs.
     */
    private fun openTabs(nodes: List<UiNodeSnapshot>, byId: Map<String, UiNodeSnapshot>): Map<String, String> {
        fun pressed(n: UiNodeSnapshot) = n.clickable || "ACTION_CLICK" in n.actions
        fun words(n: UiNodeSnapshot): String = n.text.trim().ifBlank { n.contentDescription.trim() }.ifBlank {
            joinHostLabels(nodes.filter { it.windowId == n.windowId && it.visibleToUser && it.path.startsWith(n.path + "/") }
                .map { it.text.trim().ifBlank { it.contentDescription.trim() } })
        }
        val open = linkedMapOf<String, String>()
        for (node in nodes) {
            if (!node.selected || !node.visibleToUser || node.editable || pressed(node) || node.role !in setOf("generic", "text", "")) continue
            val beside = node.parentId?.let(byId::get)?.childIds.orEmpty().mapNotNull(byId::get).filter { it.id != node.id && it.visibleToUser }
            if (beside.any { it.selected }) continue
            if (beside.none { pressed(it) && it.bounds.top == node.bounds.top && it.bounds.bottom == node.bounds.bottom && words(it).isNotBlank() }) continue
            words(node).takeIf { it.isNotBlank() }?.let { open[node.id] = it.take(80) }
        }
        return open
    }

    fun foldTalkBackHosts(nodes: List<UiNodeSnapshot>): List<UiNodeSnapshot> {
        if (nodes.isEmpty()) return nodes
        val byId = nodes.associateBy { it.id }
        val open = openTabs(nodes, byId)
        val labels = linkedMapOf<String, MutableList<String>>()
        val roles = linkedMapOf<String, String>()
        val demote = linkedSetOf<String>()
        for (node in nodes) {
            if (node.clickable || node.editable || "ACTION_CLICK" in node.actions) continue
            if (node.role !in setOf("text", "generic", "image", "")) continue
            val ownLabel = node.text.trim().ifBlank { node.contentDescription.trim() }
            if (ownLabel.isBlank()) continue
            var parentId = node.parentId
            repeat(6) {
                val parent = parentId?.let(byId::get) ?: return@repeat
                val relative = firstStrongRelative(parent, byId)
                val attach = when {
                    relative != null && deferGenericHost(parent, relative) -> relative
                    parent.editable || isActivatable(parent.clickable, parent.actions) -> parent
                    else -> null
                }
                if (attach != null) {
                    labels.getOrPut(attach.id) { mutableListOf() }.add(ownLabel)
                    roles[attach.id] = when {
                        isRow(attach.className, attach.resourceId) -> "row"
                        else -> inferRole(
                            className = attach.className,
                            clickable = true,
                            editable = attach.editable,
                            checkable = attach.checkable,
                            scrollable = attach.scrollable,
                            selected = attach.selected,
                            text = attach.text.ifBlank { ownLabel },
                            contentDescription = attach.contentDescription,
                            resourceId = attach.resourceId,
                            actions = attach.actions,
                        )
                    }
                    if (attach.id != parent.id && deferGenericHost(parent, attach)) {
                        demote += parent.id
                    }
                    return@repeat
                }
                parentId = parent.parentId
            }
        }
        if (labels.isEmpty() && roles.isEmpty() && demote.isEmpty() && open.isEmpty()) return nodes
        return nodes.map { node ->
            val promoted = labels[node.id]
            val role = roles[node.id]
            val demoted = node.id in demote && promoted == null
            when {
                node.id in open -> node.copy(text = open.getValue(node.id), role = "tab")
                demoted -> node.copy(
                    clickable = false,
                    actions = node.actions.filter { it != "ACTION_CLICK" },
                )
                promoted == null && role == null -> node
                else -> node.copy(
                    text = node.text.ifBlank { joinHostLabels(promoted.orEmpty()) },
                    clickable = true,
                    role = role ?: node.role,
                    actions = if ("ACTION_CLICK" in node.actions) node.actions else node.actions + "ACTION_CLICK",
                )
            }
        }
    }
}
