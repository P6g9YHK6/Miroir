# Accessibility

Miroir should work for everyone, whether you see, hear, touch or type differently. The aim is [WCAG 2.2](https://www.w3.org/TR/WCAG22/) level AA, for the app and for the page viewers open. Nobody has certified it; what's below is what the project tests itself.

## What works

**In the app**

- Text has a contrast of at least 4.5:1 in every theme, and there is a high contrast theme
- Every control has a name for TalkBack, and starting, stopping and errors are announced
- Every control is at least 48 dp in size
- Text can be set to twice its size in Android without any button losing part of its label
- On a TV, everything is reached with the remote's arrows, and the control in focus has a thick ring in the theme's text colour

**On the viewer page**

- Everything can be reached and used with the keyboard, and you can see where you are
- Buttons have names, tooltips and [keyboard shortcuts](README.md#viewer-shortcuts)
- Single-letter shortcuts can be turned off in the page's settings, for example if you use speech input. Alt+Shift with the letter keeps working
- The controls don't fade out while you are on them with the keyboard
- Nothing moves if your system asks for reduced motion
- The headset view, which fills the screen and can feel like motion, only starts when asked for, and Escape or Back ends it
- What is on or off is never shown by colour alone
- Controlling a TV, the remote in the dock has a name on each key, and the keyboard's arrows, Enter and Escape do the same

Both come in 14 languages.

Most of this is checked automatically on every change, with Google's Accessibility Test Framework for the app and axe-core for the page.

## Known limits

- The stream is a picture. A screen reader on the viewer's side can't read what is on the phone, and there are no captions for its sound
- While you control the phone, most keys go to the phone. Alt+Shift with a letter still works the page's buttons
- The automated checks can't tell how it sounds. Miroir hasn't been tested by someone who relies on TalkBack or another screen reader, so reports are very welcome

## The accessibility permission

Remote control can use Android's accessibility service. This is separate from everything above, and you don't need it to share your screen.

- It's off until you turn it on in Android's settings
- It's used for remote control: touches, the Back, Home, Recents and notifications buttons, volume, and typing into the text field in use. With **Show the app in front to viewers** on, it also reads the app title in front
- It doesn't ask Android to report what happens in other apps. With that switch off (the default), it sends nothing to anyone. With it on, every 2 s while someone watches, it reads the app title in front and sends it to the viewers
- To turn it off, open Android's settings, then Accessibility, then Miroir

## Reporting a problem

[Open an issue](https://github.com/P6g9YHK6/Miroir/issues/new/choose) and say what you were trying to do, what got in the way, and which screen reader, keyboard or setting you use. The Miroir and Android versions help too, and the browser if it's about the page.
