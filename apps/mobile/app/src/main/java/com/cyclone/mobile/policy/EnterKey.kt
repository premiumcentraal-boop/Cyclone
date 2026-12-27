package com.cyclone.mobile.policy

/**
 * What an app says Enter does in the box that has the cursor. Android hands that to the window with the keyboard, and while a task
 * runs that is Cyclone's own bar: the app had said "search", nobody heard it, and the owner was asked to approve a message.
 */
object EnterKey {
    /** The app the keyboard is with, and whether that app calls the key Search. */
    class Told(val app: String?, val searches: Boolean)

    /**
     * Whether Enter searches in [app]. Only when the keyboard is with somebody else does Cyclone step back and wait until the app
     * has it, at most [WAIT_MS]: this runs just before a question to the owner, never on a way that is already clear.
     */
    fun searches(app: String, told: () -> Told?, steppedBack: (() -> Boolean) -> Boolean, pause: (Long) -> Unit = { Thread.sleep(it) }): Boolean {
        told()?.takeIf { it.app == app }?.let { return it.searches }
        return steppedBack {
            var answer = told()?.takeIf { it.app == app }
            var waited = 0L
            while (answer == null && waited < WAIT_MS) {
                pause(LOOK_MS)
                waited += LOOK_MS
                answer = told()?.takeIf { it.app == app }
            }
            answer?.searches == true
        }
    }

    const val WAIT_MS = 800L
    private const val LOOK_MS = 40L
}
