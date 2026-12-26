# Cyclone 5.4.0 RC18 (542), Driver 9.6

A prerelease for Android 13 and newer. Everything since 5.3.0 RC1. Nothing here knows an app, a site or a game by name.

## New in RC18

- **A finger no longer presses the bar that lies over a row.** Cyclone judged what is on top by how deep something is nested; it
  now uses the order in which Android paints. A covered row is opened without a finger.
- **A search on a page with a second search box no longer asks to approve a message.** Only when the page itself marked that part
  as its search, and never for a box that takes messages too.
- **Stopping a task that waited for you frees the bar.** It stayed paused and took no new task.
- **The glass is calm.** It made strong colours stronger and took a wallpaper's most striking colour for the whole wallpaper, so a
  dark violet home screen had an electric blue bar. It now takes on the hue behind it, with a ceiling on its strength.
- **"Ask Cyclone" is no longer cut off** with large display or type settings.
- **The card says what Cyclone asks you to do**, not only that you have to finish.

## New in RC17

- **One choice of three looks**: Fast, a middle one and Premium, instead of two settings that could be combined eight ways.
- **Hold the power button to call Cyclone**, once you choose Cyclone as the assistant in Android. The small floating button is off;
  you can turn it back on.
- **A microphone on every overlay of a running task.** What you say goes to that task and can change its course.
- **A run writes down how much of it could be repeated without the AI.** Only counts and a fixed reason, no words from the screen.
  Nothing is repeated yet.

## One Cyclone

- **Every bar is the same glass.** The empty bar, typing, listening, the small working card, the opened card, a changed plan and
  the voice panel each had their own material; the working card and voice were blue, the rest was not. They now share one glass
  that takes the colour of the app behind it, blurs what would mix with the words, and lights up softly when you speak.
- **No picture of the previous app stays behind in the glass** when another app comes to the front.
- **One Ask bar at a time.** Inside Cyclone the floating bar lay over the app's own tab bar, right under its own Ask bar. It now
  steps aside there while nothing is going on, and comes back for a task, a question or a draft.
- **The Ask bar inside the app starts tasks too.** It only knew a list of verbs, so "find a photo of a hippo and save it" was
  talked about and never done. A request of its own now goes where the floating bar sends it; a conversation stays one.
- **An answer is checked against everything the phone read.** The final check saw only the last page. A right answer about three
  mountains, looked up on three pages, was doubted, done over and reported as "please check". The phone now says of every
  figure and name in the answer on which page it stood, and also when a figure stood nowhere.
- **Type a change while a task runs.** The mark on the working card opens the Ask bar over any app; there it could only be spoken.
  The final check knows about the change: "three is enough" is judged as three, not as one of the four missing.
- **Your tap on the text line counts while Cyclone is busy.** Its windows take no focus while it acts, so two of three taps there
  got no keyboard. The tap is remembered and the keyboard follows.
- **One movement without an answer no longer ends a task.** Android sometimes never says whether a swipe was made, for example when
  you touch the screen in the same second. Cyclone stopped the whole task then and its card vanished. It now looks at the screen
  and goes on; it never repeats that movement blindly, and two in a row still stop it, with a card that says so.
- **The Ask bar keeps its glass under a card that waits for you.** It turned blue there, under a grey card. And a finished task no
  longer says "Working" under "Done".
- **A task you paused says "Paused" and "Resume".** Its card said "Needs you" and "I'm done", and that button did nothing.
- **White on white is gone.** While the picture of the app below was not there yet, the glass was so thin that the choice between
  Steer, Queue and Parallel could not be read over a white page.
- **Typing works at the first try far more often.** In 46 recorded runs half of the typing steps failed (36 of 71). A search bar
  that opens another box is now typed into there, as a person does; before, Cyclone touched the same place again and pressed an old
  search. And a box that has the cursor stays the same box while suggestions load around it.
  The same for text that goes "to the box with the cursor" without naming one.
- **Enter in a page's own search box asks nothing.** Such a box has no name but does say "Search ..."; Cyclone asked the owner
  to approve "Send a message" there. A box that also takes messages, or one in a form, still asks.
- **An empty page is read again.** Android keeps a copy of a page until the app reports a change; a page that was read while it was
  still empty could stay empty for Cyclone, though you saw a search box with a cursor.
- **Enter goes to the box that was meant.** What a box holds is hidden from the model's side, so a filled box of a web page was
  described as "a text box", and the browser's address bar fitted that first. Cyclone judged Enter by the wrong box, asked the owner
  to approve a message nobody was sending, and could have pressed Enter in the address bar. Its place now goes with it.
- **Correcting a digit asks nothing.** The backspace key of a keypad is called "Delete", so Cyclone asked the owner to approve that
  something was deleted. A key of the pad itself, with the cursor in an ordinary box, is backspace; every other Delete still asks.
- **Swipes work on long pages.** Reading the page just before a swipe had a limit of a quarter second and a long article takes
  longer, so no swipe ever got through there.
- **No keys in front of an old sum.** An app can put back what stood in a box a moment after it opened. That is looked at once
  more before a series of keys.
- **The answer is always on the screen when a task ends.** The card was folded at the end, and only a card that had been folded
  before kept a "Done" bar. In 5 of 12 finished runs the answer was ready while the screen showed an empty Ask bar.
- **A finished task shows the app it worked in**, not the one that happened to be in front.
- **A row and its own title are one thing.** Suggestions under an address bar were refused because the title line inside can be
  pressed too; that was half of all refused taps. When something really lies on top, Cyclone now says what.
- **No look while an app is still opening.** The page was seen beside its place, and the press after it was refused.
- **A doubt no longer sends Cyclone through your own things.** One empty tab too many is not a broken task, and it is not a
  reason to look through all your tabs.
- **A floating video is no longer mistaken for the page.** With a small YouTube window over the Play Store, two of three screens
  were read as YouTube's, and moves on the store page were refused. The app that fills the screen is the page.
- **The same answer is not looked up over and over.** When the final check stays in doubt and Cyclone comes back with the same
  figures, it says so after two more looks. One task went on for four minutes with an answer it already had.
- **A remembered route keeps no words of the request.** An independent review found that the request itself, with what was
  typed in it, stood in the route file. It is now a fingerprint, also for routes that were saved before.
- **A limit is not a refusal.** "See how long the drive takes. Do not start navigation." was read as "do nothing", because a "not"
  and a "start" stood somewhere in it, and the request vanished. Only a request that is a "don't" from start to end is left alone.
- **A short answer is always shown.** An answer the phone knows at once was ready before the Ask bar had opened, and was then skipped.
- **Light tasks drive themselves too.** They were planned by a second model and carried out by the small ones: a look-up lost
  25 of its 63 seconds, and another 35 of its 79, to steps those doubted. Every task now starts the same way, with your model.
- **The Ask bar never hides behind the keyboard**, also on phones that don't tell it how tall Android's own bottom strip is.
- **Classic keeps its Cyclone blue**, Lite and High contrast keep their solid panels.
- **The card says what is happening**: "Opening Chrome", "Typing", "Scrolling" instead of "No step details yet". Never what is typed
  or read.
- **"Please check" instead of "Couldn't finish"** when the work was done but could not be proved.
- **Sharing the screen puts nothing of Cyclone on the screen.**

## Faster and surer

- **It acts first and proves after.** The owner's model moves in its first turn and hands routine work to the crew.
- **It waits for a page to arrive**, takes one look per move, and types a keypad in one go: the
  first and the last key are checked in full, the ones between with a glance.
- **It no longer waits for a loading sign nobody can see.** A bar that was scrolled away, or a heading that happened to say
  "Opening", held a task up for ten seconds. A sign on a page where nothing moves is let go after three.
- **Taps under Cyclone's own bar arrive**, swipes work while the bar has the keyboard, and your finger goes first.
- **Long tasks have a clock.** Cyclone knows how long it has been working, reports the last state and not an old one, and
  goes back to work when the final check finds something undone.
- **The final check judges what was asked and what was forbidden apart.** Finished tasks with a few "don'ts" ended in
  "Couldn't confirm".
- **The phone counts new files itself.** One run said a photo was saved while nothing was. The final check now gets Android's own
  count of photos, videos, sound and downloads since the task began, zero included, with the kind and Android's own number of each
  and the move that brought it. No name, no content.
- **A long task is judged by how it began too**, not only by its last moves.
- **It remembers a way that worked.** After a checked run the same request starts with that route as advice. No typed text, nothing
  from private pages, and the screen always decides.
- **Fewer questions.** Looking something up in a search or address bar asks nothing. Send, Pay, Post and Delete still do.

## Your voice during a task

- A remark about the running work changes its course. Words that change nothing get an answer instead of silence.

## Linked to your PC without a cable

- Off until you turn it on. Pair once over USB; both show the same six digits. After that the PC finds the phone on your own
  Wi-Fi, encrypted, and a move is never made twice or late after a drop.
- **Every step of a run is kept on the phone until your PC has it**, so a wireless run is as well recorded as one over USB.
- **Drawing pad for agents**: a line drawn on the PC is followed on the phone as one finger.

