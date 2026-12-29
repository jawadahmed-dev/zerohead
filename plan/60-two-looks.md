# 60. Two looks: Ashfall and Photocopy

Status: asked for by the owner ("darker and grittier") and chosen from mockups on 2026-12-29. Built the same day in the web app, on the website and in the phone apps, in light and dark. The terminal app and the desktop app's setup window have Ashfall. No migration and no API level.

`DESIGN.md` describes both. The green look of `plan/56`, Classic and Alpine are gone. Whoever had stored one of them gets Ashfall.

## Decided while building

- **Ashfall is the default**, because it is the closer of the two to what people know. Light or dark still follows the system until somebody chooses.
- **One red in Photocopy.** A character that needs the owner is printed in red whatever its own colour is. A blue one would have broken the rule that only one colour means "needs you".
- **The colour of a character** is shown as it is only where it is chosen.
- **On a phone the hills are lower**, so the line under the headline never lies on them.
- **Weak colours** the check found were made stronger: `light` in Photocopy and `done` in light Ashfall.
- **The app icons** stay. They were charcoal already.

## The artwork

`design/art/` was made from the ridge the looks before had. Its sun was cut out, because the page draws its own. Ashfall maps lightness to warm grey. Photocopy is a halftone: dots 9 px apart in the large picture and 6.6 px in the small one, with a few lost dots and four scratches. The files are the originals now: change them as pictures. The phone apps have copies in `composeResources/drawable`, with `_` for `-`.
