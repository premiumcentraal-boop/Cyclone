# Cyclone 5.3.0-rc.1-telepathic.8 (524), Driver 9.4

Repairs from the runs on the owner's Pixel with 523. Nothing here knows an app, a site or a game by name.

## Questions to the owner

- **Enter goes to the text box that was typed in.** While typing, suggestions renumbered the page, and Enter could end up on
  another button. Cyclone then asked "Send a message in ..." for an ordinary web address, and the run stood still for nine minutes.
- **Looking something up asks nothing.** The Search key, and the arrow and the cross of the one search or address bar of a
  page, are no message and no deletion. A page with a second text box, or a box for an e-mail or home address, is a form and
  keeps asking; so do Send, Pay, Post and Delete.
- **Words typed in a message box don't make it a search field.** "Can you find it?" used to pass as one.
- **The cross on a question is a no.** It did nothing during a Mind run, so the owner could only say yes.
- **No code in a page.** Cyclone doesn't type `javascript:` addresses.

## Moving

- **Swipes work while Cyclone's own bar has the keyboard.** A task typed in the bar left the page under it "not in use", and every
  swipe on the Pixel was refused (25 of 25 in the last run). The page in use is now the largest one under Cyclone's own bar.
  Android's own panel or keyboard in front still stops a swipe.
- **A tap under Cyclone's own bar arrives.** The bar stepped aside too late, so taps landed on Cyclone itself and were lost in
  silence: nine in one calculator sum. It now waits a little longer, and a tap that only touched the bar is made once more.
- **The owner's finger goes first.** While it is on the bar, Cyclone doesn't tap there, so a held Stop is no longer let go.
- **A keypad is typed in one go.** The sequence stopped after every key, because the display changes with each one. It goes on
  as long as all asked keys are still themselves in their own place.

## Finishing

- **The last check reads what the owner will be told.** Before, a goal such as "tell me what you saved" always looked undone,
  so good runs ended with "Couldn't confirm". The answer counts as a claim, not as proof.

## Known limits

- Tested by unit tests only (3,385, none failed). The Pixel still has to show it.
