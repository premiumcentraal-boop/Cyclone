package com.cyclone.mobile.mind

import com.cyclone.mobile.PhoneSettingsPages
import com.cyclone.mobile.mind.MindToolSpec.Companion.array
import com.cyclone.mobile.mind.MindToolSpec.Companion.boolean
import com.cyclone.mobile.mind.MindToolSpec.Companion.integer
import com.cyclone.mobile.mind.MindToolSpec.Companion.objectSchema
import com.cyclone.mobile.mind.MindToolSpec.Companion.string
import org.json.JSONObject

/** Ordered model-facing names, descriptions and schemas. Runtime availability and action authority stay
 * in PhoneMindToolbox and its ports; adding a definition does not grant permission to execute it.
 */
internal object MindToolCatalog {
    val VALUE_KINDS = linkedSetOf("text", "name", "email", "phone", "date", "number", "address", "choice")

    val PORT_OUT = listOf("run.event", "log.line", "screen.shot", "page.text", "account.fields")

    val PORT_IN = listOf("code.in", "value.in", "link.in", "file.in")

    val PORT_STAGES = listOf("started", "page", "step", "needs_you", "created", "done", "failed", "cancelled")

    val SLOTS = linkedMapOf(
        "password" to "password",
        "username" to "username",
        "email" to "email",
        "phone_number" to "phone",
        "one_time_code" to "otp",
        "pin" to "pin",
        "card_number" to "card.number",
        "card_expiry" to "card.expiry",
        "card_cvc" to "card.cvc",
    )

    const val FIND_SCROLLS = 4

    const val MAX_SEQUENCE = 24

    private val REF = string("An element ref from the latest screen, like e3.")

    val SPECS: List<MindToolSpec> = listOf(
        MindToolSpec("screen_read", "Read the current screen: app, visible text and the controls with their refs."),
        MindToolSpec("screen_look", "Take a screenshot to see the screen as an image (icons, pictures, layouts the text misses), plus the text description."),
        MindToolSpec("screen_find", "Find elements on the current screen matching a description, including ones not listed in the screen summary. " +
            "When nothing matches, it goes to the match further along a web page, or scrolls down (up to $FIND_SCROLLS screens), unless scroll is false.",
            objectSchema("query" to string("What to look for, e.g. \"install button\" or \"search\"."),
                "scroll" to boolean("Scroll down to look further when nothing matches (default true)."),
                required = listOf("query"))),
        MindToolSpec("tap", "Tap an element.", objectSchema("ref" to REF, required = listOf("ref"))),
        MindToolSpec("tap_sequence", "Tap several elements of the current screen in order, in one call: keys of a keypad or " +
            "calculator, a row of options. Goes on while those elements stay where they are; stops at the first tap that doesn't go through or when the page changes. Use refs from the latest screen.",
            objectSchema("refs" to array("The refs to tap, in order (1 to $MAX_SEQUENCE), e.g. [\"e12\", \"e13\", \"e20\"].", string("A ref like e12.")),
                required = listOf("refs"))),
        MindToolSpec("signup_page", "Sign-up mapping: record the sign-up page on screen before you continue from it. List every field " +
            "the page asks for: its label as shown, its kind, whether it is required, the format hint the app shows, and a picker's " +
            "options. Never the value you type or were given: the map is a template for the next accounts.",
            objectSchema("title" to string("The page's heading, e.g. \"What's your birthday?\"."),
                "fields" to array("The page's fields, in order.", objectSchema(
                    "label" to string("The field's label or placeholder as the app shows it."),
                    "kind" to string("What the field is.", com.cyclone.mobile.mind.signup.SignupFieldKind.entries.map { it.wire }),
                    "required" to boolean("False only when the app marks it optional."),
                    "hint" to string("The app's own format hint, e.g. \"At least 6 characters\". Never an example value."),
                    "choices" to array("A picker's options as shown (e.g. Female, Male, Custom).", string("One option.")),
                    required = listOf("label", "kind"))),
                "continue" to string("The control that goes to the next page, e.g. Next."),
                "check" to string("Only when this page is a step a person must do.", com.cyclone.mobile.mind.signup.SignupCheck.entries.map { it.wire }),
                required = listOf("title", "fields", "continue"))),
        MindToolSpec("signup_final", "Sign-up mapping: before the control that creates the account, name it here. Cyclone asks the owner; " +
            "press it only when this tool says the owner approved.",
            objectSchema("control" to string("The control's label, e.g. Sign up."), required = listOf("control"))),
        MindToolSpec("signup_done", "Sign-up mapping: save the map. complete=true only when the account was created after the owner's approval.",
            objectSchema("complete" to boolean("Whether the whole flow was walked to the account being created."), required = listOf("complete"))),
        MindToolSpec("setup_page", "Account Setup: say which page of the sign-up map you are on, before you continue from it. " +
            "changed=true when the page differs from the map; check=… when it is a step only a person can do.",
            objectSchema("page" to integer("The page number in the sign-up map."),
                "changed" to boolean("True when the screen differs from the map's page."),
                "check" to string("Only for a person's step.", com.cyclone.mobile.mind.signup.SignupCheck.entries.map { it.wire }),
                required = listOf("page"))),
        MindToolSpec("setup_done", "Account Setup: record the result. created=true only when the account exists; give its handle as shown.",
            objectSchema("created" to boolean("Whether the account now exists."),
                "handle" to string("The account's handle or username as the app shows it."),
                "why" to string("When not created: why (the name is taken, a limit, the owner stopped it)."),
                required = listOf("created"))),
        MindToolSpec("go_to", "Walk to a screen of the current app using its learned map (shown as \"Map of …\" once you are in a learned app), " +
            "or do an ability from the app's manual (handles like a3 from abilities_find or the manual lines). Cyclone taps the known way itself, " +
            "checking the screen after every step, and stops if anything differs. It never chooses, types or confirms: that stays yours.",
            objectSchema("screen" to string("A screen handle from the map, like s3 (or its title exactly as the map shows it). Not a goal."),
                "ability" to string("An ability handle from the manual, like a3."))),
        MindToolSpec("abilities_find", "Search the app's manual for things you can do that fit a goal, with the path and how sure the manual is. " +
            "Cheaper than exploring: use it first in an app that has a manual.",
            objectSchema("goal" to string("What you want to do, in plain words, e.g. \"see message requests\"."),
                "app" to string("The app's name or package; default: the app on screen."), required = listOf("goal"))),
        MindToolSpec("how_to_find", "How to find one item in a list of the app (a chat, a person, a file): its search, order and groups, from the manual.",
            objectSchema("list" to string("Which list, e.g. \"chats\" or \"followers\"."), "app" to string("The app's name or package; default: the app on screen."))),
        MindToolSpec("long_press", "Long-press an element.", objectSchema("ref" to REF, required = listOf("ref"))),
        MindToolSpec("swipe", "Swipe on the screen or on one element: carousels, tabs, photos, stories, the next video, horizontal lists. " +
            "left moves the content left. Your hands pick where the thumb lands and how it moves; say only what you want.",
            objectSchema("direction" to string("Which way the content moves.", listOf("left", "right", "up", "down")), "ref" to REF,
                "distance" to string("How far.", listOf("short", "long")),
                "speed" to string("gentle to move carefully, flick for a quick throw; default normal.", listOf("gentle", "normal", "flick")),
                "style" to string("Optional path: arc (a thumb's sweep), straight-ish or s-curve. Leave it out to vary naturally.",
                    listOf("arc", "straight-ish", "s-curve")),
                "then" to array("Optional: up to 4 more swipes right after this one, in order, when you would make them whatever shows " +
                    "up in between (three photos on). When each move brings something new that decides the next one, send one or " +
                    "two at a time and look: a look costs less than a wrong move. Each is checked; it stops when another page " +
                    "opens or nothing moves further.",
                    string("Which way.", listOf("left", "right", "up", "down"))), required = listOf("direction"))),
        MindToolSpec("double_tap", "Double-tap an element: like a post or zoom into a photo the way people do.",
            objectSchema("ref" to REF, required = listOf("ref"))),
        MindToolSpec("drag", "Press and hold an element, carry it and drop it: onto another element (to_ref) to move or reorder " +
            "it, or by direction for sliders and handles. Dropping on Trash or Bin asks the owner.",
            objectSchema("ref" to REF, "to_ref" to string("Where to drop it: a ref from the latest screen."),
                "direction" to string("Instead of to_ref: which way to drag.", listOf("up", "down", "left", "right")),
                "distance" to string("How far, with direction.", listOf("short", "medium", "long")), required = listOf("ref"))),
        MindToolSpec("zoom", "Zoom with two fingers: maps, photos, documents, small text. Optionally on one element.",
            objectSchema("direction" to string("in makes things bigger.", listOf("in", "out")), "ref" to REF,
                "amount" to string("How much; default normal.", listOf("a little", "normal", "a lot")), required = listOf("direction"))),
        MindToolSpec("draw", "Draw inside a drawing or signature box (ref) only: a shape, or up to 4 lines of points from 0 to 1 " +
            "across the box. A signature always asks the owner first.",
            objectSchema("ref" to REF, "shape" to string("A shape to draw.", listOf("circle", "check", "underline", "zigzag", "scribble", "signature-style")),
                "strokes" to JSONObject().put("type", "array").put("description", "Instead of shape: lines, each a list of [x, y] from 0 to 1 inside the box."),
                required = listOf("ref"))),
        MindToolSpec("tap_point", "Tap a point of the last screenshot, for things that have no ref (unlabelled icons, images, games, maps). Use refs whenever one exists. " +
            "With hold it presses and holds there, which opens a menu on many pictures and items.",
            objectSchema("x" to integer("Pixels from the left of the screenshot."), "y" to integer("Pixels from the top of the screenshot."),
                "hold" to boolean("Press and hold instead of a tap."), required = listOf("x", "y"))),
        MindToolSpec("type_text", "Replace the text in a text field. Not for passwords, codes or card numbers (use vault_fill). " +
            "Set press_enter to submit, e.g. to search. If a ref is refused, tap the box (tap or tap_point), then type_text with focused=true and no ref.",
            objectSchema("ref" to REF, "text" to string("The full text the field should contain."),
                "focused" to boolean("Type into the text box that has focus (after tapping it) instead of a ref."),
                "press_enter" to boolean("Press the keyboard's Enter/Search key afterwards."), required = listOf("text"))),
        MindToolSpec("press_enter", "Press the keyboard's Enter/Search/Go key in a text field.", objectSchema("ref" to REF, required = listOf("ref"))),
        MindToolSpec("scroll", "Scroll the screen, or one list when ref is given. It says how far it went.",
            objectSchema("direction" to string("down shows more below, up goes back.", listOf("down", "up")), "ref" to REF,
                "distance" to string("page (default) goes on without skipping a row; short is a few rows; far skips ahead.", listOf("short", "page", "far")),
                required = listOf("direction"))),
        MindToolSpec("back", "Press Android Back."),
        MindToolSpec("home", "Go to the Home screen."),
        MindToolSpec("wait", "Wait for the phone (loading, a countdown), optionally until some text appears, then read the screen.",
            objectSchema("seconds" to integer("How long to wait at most.", 1, 30), "until_text" to string("Stop waiting as soon as this text is on screen."))),
        MindToolSpec("open_app", "Open an installed app by name or package.", objectSchema("app" to string("App name or package."), required = listOf("app"))),
        MindToolSpec("open_link", "Open a link: a website (https://…), a Play Store page (market://details?id=<package>), a map (geo:…), or a mail/phone/sms composer. Not for moving inside an app.",
            objectSchema("url" to string("The link."), required = listOf("url"))),
        MindToolSpec("open_settings", "Open a page of Android Settings directly.",
            objectSchema("page" to string("Which page.", PhoneSettingsPages.pages.keys.toList()),
                "app" to string("For app_details and app_notifications: the app's name or package."), required = listOf("page"))),
        MindToolSpec("set_timer", "Start a countdown timer. Done directly, without opening the clock app or taking the owner's screen.",
            objectSchema("hours" to integer("Hours.", 0, 24), "minutes" to integer("Minutes.", 0, 1440), "seconds" to integer("Seconds.", 0, 86400),
                "label" to string("Optional name for the timer."))),
        MindToolSpec("set_alarm", "Create an alarm. Done directly, without opening the clock app or taking the owner's screen.",
            objectSchema("hour" to integer("Hour, 0-23.", 0, 23), "minute" to integer("Minute, 0-59.", 0, 59), "label" to string("Optional name."),
                required = listOf("hour", "minute"))),
        MindToolSpec("calendar_find", "Read the owner's calendar directly (no app, no screen): events between from and to, optionally only those whose title contains query.",
            objectSchema("from" to string("Start, like 2026-10-03 or 2026-10-03T09:00. Default: today."),
                "to" to string("End, like 2026-10-10. Default: a week after from."), "query" to string("Part of the event title."))),
        MindToolSpec("calendar_add", "Add an event to the owner's calendar directly (no app, no screen), checked by reading it back. Use this instead of opening a calendar app.",
            objectSchema("title" to string("What the event is."), "start" to string("Local start like 2026-10-03T19:00, or a date alone for a whole day."),
                "end" to string("Local end like 2026-10-03T20:00 (or give duration_minutes)."), "duration_minutes" to integer("Length in minutes; default 60.", 1, 20160),
                "all_day" to boolean("A whole-day event."), "location" to string("Where."), "notes" to string("Details for the description."),
                "reminder_minutes" to integer("Remind this many minutes before.", 0, 40320),
                "calendar" to string("A calendar's name, only if the owner named one."), required = listOf("title", "start"))),
        MindToolSpec("contact_find", "Look up a person in the owner's contacts directly (no app, no screen): names with their phone numbers and email addresses.",
            objectSchema("query" to string("A name or part of one, or part of a number."), required = listOf("query"))),
        MindToolSpec("notifications", "List recent notifications (newest first) with ids n1, n2…"),
        MindToolSpec("open_notification", "Open a notification from the latest notifications list.",
            objectSchema("id" to string("The notification id, like n1."), required = listOf("id"))),
        MindToolSpec("reply_notification", "Reply to a message straight from its notification (marked [can reply]), without opening the app, " +
            "so the owner keeps using their phone. The owner approves the exact text first.",
            objectSchema("id" to string("The notification id, like n1."), "text" to string("The reply to send."), required = listOf("id", "text"))),
        MindToolSpec("apps_list", "List the installed apps, optionally filtered.", objectSchema("query" to string("Part of a name or package."))),
        MindToolSpec("recall", "Look up what Cyclone remembers about the owner, apps and routes that worked before.",
            objectSchema("topic" to string("What you want to know."), required = listOf("topic"))),
        MindToolSpec("owner_ask", "Ask the owner a question and wait for the answer. Only for decisions or information you cannot find yourself; never for passwords or codes.",
            objectSchema("question" to string("A short, specific question."), "choices" to array("Optional answer options.", string("An option.")),
                required = listOf("question"))),
        MindToolSpec("owner_takeover", "Hand the phone to the owner for a step only they can do (a CAPTCHA, a security check, a biometric prompt, something you are not allowed to do) and wait until they hand it back.",
            objectSchema("what" to string("Exactly what the owner should do, in one or two sentences."), required = listOf("what"))),
        MindToolSpec("owner_fill", "Ask the owner for personal details you need and cannot find on the phone (first and last name, birth date, address, phone number…) on one quick card. The owner types them, or takes over and does it by hand. Link each value to its field with ref so Cyclone types it for you. Not for passwords, codes or card numbers (use vault_fill).",
            objectSchema("reason" to string("One short sentence: what the details are for."),
                "fields" to array("The values needed, in form order.", objectSchema(
                    "label" to string("What the owner sees, e.g. First name."),
                    "kind" to string("What kind of value.", VALUE_KINDS.toList()),
                    "ref" to string("The field on the current screen where the value goes, if there is one."),
                    "choices" to array("For kind choice: the options.", string("An option.")),
                    required = listOf("label"))),
                required = listOf("reason", "fields"))),
        MindToolSpec("vault_fill", "Have the owner fill a secret field (password, code, card) through the Secrets Card. The value never reaches you. " +
            "For a code sent by text to this phone's own number, what=one_time_code fills it from the text by itself. " +
            "For a login (username, email, phone_number, password) an account this phone keeps for the app fills first; " +
            "when several fit, name one with account. An account bound to another profile or phone asks the owner first, with your reason.",
            objectSchema("ref" to REF, "what" to string("What the field needs.", SLOTS.keys.toList()), "reason" to string("Short reason shown to the owner, e.g. Sign in to Gmail."),
                "account" to string("The saved account's handle, when several fit (e.g. @brandone)."),
                required = listOf("ref", "what"))),
        MindToolSpec("port_send", "Send something to the owner's PC on a Cyclone Port, for the plugins there (a log, a sheet, a chat). " +
            "run.event: a stage of this run with a short note. log.line: one line of text. screen.shot: the current screen as an image. " +
            "page.text: the current screen's text. account.fields: named non-secret facts, e.g. {\"username\": \"…\"}. " +
            "Private screens (secret fields, banking) are never sent. Never send passwords or codes.",
            objectSchema("port" to string("A standard output port, or an extension/file.out advertised by an approved PC plugin."),
                "plugin" to string("For plugin workflows, the approved plugin name. Never guess."),
                "data" to JSONObject().put("type", "object").put("description", "Plugin request object from its schema. Never credentials."),
                "source" to string("For file.out: attachment (the owner-supplied portrait).", listOf("attachment")),
                "stage" to string("For run.event: the stage.", PORT_STAGES),
                "text" to string("For run.event (the note) or log.line (the line)."),
                "fields" to JSONObject().put("type", "object").put("description", "For account.fields: name → short value.")
                    .put("additionalProperties", JSONObject().put("type", "string")),
                required = listOf("port"))),
        MindToolSpec("port_wait", "Wait for something the owner's PC brings in on a Cyclone Port. code.in: a sign-in or verification code " +
            "for the app or site on screen; it stays on the phone, you only learn that it came, then fill it with vault_fill " +
            "what=one_time_code. value.in: a value for this run. link.in: a link, opened on the phone (you see only its site). " +
            "file.in: a photo, video or audio file saved to the phone. Blocks until it comes or the time runs out.",
            objectSchema("port" to string("The port.", PORT_IN),
                "plugin" to string("Optional approved plugin name to correlate its own workflow."),
                "match" to objectSchema("ask" to string("schema or status, when the plugin supports it."),
                    "requestId" to string("The generation request ID."), "output" to string("The output to retrieve, e.g. front or back.")),
                "ask" to string("What you are waiting for, in a few words, e.g. Instagram sign-in code. Never a secret."),
                "seconds" to integer("How long to wait in seconds (default 120).", 5, 600),
                required = listOf("port"))),
        MindToolSpec("plan_update", "Write or update your plan for this mission. The owner sees it. When you change course " +
            "(a step is blocked, something new came up, the owner changed the task), say so with divert; the owner sees the change.",
            objectSchema("steps" to array("The steps in order.", objectSchema("step" to string("What to do."),
                "status" to string("Progress.", MindPlanStep.STATUSES),
                "app" to string("Optional: the app this step happens in."),
                "why" to string("Optional: why this step, in a few words."), required = listOf("step", "status"))),
                "divert" to objectSchema("from" to string("What the plan was."), "to" to string("What it is now."),
                    "why" to string("Why, in a few words."), required = listOf("from", "to", "why")),
                required = listOf("steps"))),
        MindToolSpec("note", "Note a fact for later in this mission only.", objectSchema("text" to string("The fact."), required = listOf("text"))),
        MindToolSpec("remember", "Keep something for future missions: who a person is to the owner, the owner's preferences, which account " +
            "to use, how the owner uses an app, what worked. Durable things only, never secrets. Always use it when the owner asks you to remember.",
            objectSchema("fact" to string("One short, self-contained memory (for a person: what to know about them, may be empty)."),
                "kind" to string("Optional: what kind of memory.", MindMemory.KINDS.toList()),
                "person" to string("Optional: the person's name, for a memory about someone the owner told you about."),
                "relation" to string("Optional: who the person is to the owner, e.g. girlfriend, boss, mom."),
                "app" to string("Optional: the app this is about, e.g. Instagram."),
                "handle" to string("Optional: the person's name or handle in that app, e.g. lo.06."),
                "replaces" to string("Optional: the id of an older memory this one replaces, like f7."),
                required = listOf("fact"))),
        MindToolSpec("forget", "Delete a remembered fact that is wrong or outdated.", objectSchema("id" to string("The fact id, like f12."), required = listOf("id"))),
        MindToolSpec("task_finish", "End the mission as done. Only after you have seen that the goal is achieved.",
            objectSchema("summary" to string("One or two sentences for the owner."), "evidence" to string("What on the screen shows it is done."),
                required = listOf("summary", "evidence"))),
        MindToolSpec("task_give_up", "End the mission because it cannot be done.",
            objectSchema("reason" to string("Why, honestly."), "owner_next_step" to string("What the owner could do instead."), required = listOf("reason"))),
    )
}
