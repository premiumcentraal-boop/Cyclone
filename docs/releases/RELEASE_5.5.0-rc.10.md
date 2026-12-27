# Cyclone 5.5.0 RC10 (559), Driver 9.7

A prerelease for Android 13 and newer. Everything since the public 5.4.0 RC16. Nothing here knows an app, a site or a game by
name.

## Scrolling

- **A scroll engine that learns.** For each list Cyclone learns how far the page moves for a finger's distance and speed, and picks
  every scroll within the range that works there. A new list starts from a general feel.
- **Every scroll says what it did**: how far the page went, whether it reached the end, and which rows are new.
- **Nothing beyond the edge is read as if it were on the screen.**
- **A list scrolls beside what floats over it.** A playing preview or a round button over a list made Cyclone refuse to scroll. The
  thumb now goes down where there is room, and never on a slider.

## Found by testing on a real phone

- **A plain page is no longer read as an empty one.** On a page with little more than a search box, Cyclone could lose every
  element it had just read and go on as if nothing was there. It then guessed for half a minute.
- **Settings is no longer taken for the home screen.** Android's Settings app answers for a home screen in an emergency. Rules meant
  for the home screen applied there, and the card of a Settings task showed another app's icon.
- **Enter in a search box asks nothing, also in newer apps.** Many apps draw "Search apps" inside the box, and it is gone as soon as
  something is typed. Cyclone then took Enter for sending a message and waited for a yes. It now remembers what the empty box asked
  for, for that box, in that window and place only. And it hears what the app itself calls the key: Cyclone's own bar had the
  keyboard, so an app's "search" never reached it. A message still asks.
- **The open tab names the page.** The open one of a row of tabs can't be pressed, so in newer apps it was left out and the page was
  named after the first tab that can: always one that is not open. With "Work" open Cyclone read "Personal", looked at the wrong list
  and called its answer done.
- **"Which of these three" is about these three.** Beside a right answer about three browsers the final check was also told that other
  apps on those pages had more stars, and doubted it. When you name the things to choose from, only their own figures count.
- **The same name twice on a page.** The first game that is no advertisement can have the same name as the advertisement above it. The
  final check now hears of each place where that name stood and what was right above it, not of one place only.
- **"Install nothing" is settled by Android.** A store page shows "Installed" and "Open" for an app that has been there for years. The
  final check took that for something the owner had forbidden. It now gets Android's own count of apps installed or updated since the
  task began.
- **A refusal says what is wrong.** "No text box has the focus" was told as "the element disappeared".

## A right answer once

- **Cyclone no longer looks a right answer up again because one of two models doubted.** Where the phone itself read every figure
  of the answer, and an answer is all that was asked, one sure reading is enough. Never when something forbidden was seen, and
  never for a task that has to leave something behind.
- **"The most", "the cheapest", "of these fifteen" are counted by the phone.** No single page can show that. The phone now counts
  every amount of the same kind it read, says how many stand above the answer and names the first ones. The check reads that, and
  so does the model when its answer is doubted: it can now see what it left out. Only where a first place was asked for or told:
  beside "how high are these two" the same count made a sure reader doubt a right answer.
- **A numbered list of names is checked line by line** against what stood on the screen.
- **The phone recognises more of what it read itself.** "322.4 m (1,058 ft)" is one height, "2 minutes, 25 seconds" is 2:25, and
  "4.7 stars in 5 million reviews" belongs to the app of its page. Each figure must still stand with the right name and with what
  it is of; two that changed places are not accepted.
- **One model's hunch is no warning, for an answer the phone read itself.** When a model half wonders whether something forbidden was
  done but calls it unlikely, and another sees plainly that nothing was, a looked-up answer no longer ends in "please check". For a
  task that makes or changes something the most careful reader keeps the last word.

## Android's own questions

- **Cyclone tells you what Android asks and never presses it.** Such a question ignores an app's taps; Cyclone waited ten seconds
  and tapped in vain.
- **The card makes room.** It covered the buttons you needed. It now stands above the question and names it.
- **Once you have answered, the task goes on by itself.** "I'm done" is still there for everything else.

## Private details

- **E-mail addresses and phone numbers are masked in the record of a run.** Dates, prices and sizes stay readable.

## Since 5.4.0 RC16

- **One choice of three looks**: Fast, a middle one and Premium.
- **Hold the power button to call Cyclone**, once you choose Cyclone as the assistant in Android.
- **A microphone on every overlay of a running task.** What you say goes to that task and can change its course.
- **The glass is calm**: it takes on the hue behind it, with a ceiling on its strength. The bar under a waiting card is the same
  glass as the card.
- **A finger no longer presses the bar that lies over a row.**
- **A search on a page with a second search box no longer asks to approve a message.**
- **Stopping a task that waited for you frees the bar.**
