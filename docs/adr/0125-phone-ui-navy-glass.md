# 0125. Phone UI: navy glass palette with a blue accent

- Status: accepted
- Date: 2026-12-06
- Sources: the user's request to improve the app design, the Claude Design canvas "AutoBridge glass" (Home and Settings,
  English and Arabic) approved by the user, `res/values*/colors*.xml`, `ui/Kit.kt`

## Context

The phone app used an amber accent (#F2B33D) on near-black/grey surfaces, inherited from the fork. The user asked for a
better-looking app; a navy "glass" look (navy gradient background, translucent-looking cards with a hairline edge, a
cool blue accent) was mocked up in Claude Design and approved before any code was written.

## Decision

- The look is changed through the palette and the shared helpers, not per screen:
  - dark palette: navy surfaces (bg #0C1426, surf #18223A), text #EEF3FB / #9FB0C9, accent and primary #93C5FD;
  - light palette: cool-blue tinted neutrals, primary #2563EB, accent #1D4ED8;
  - medium palette: the same grey neutrals, accents muted to blue (#9DBCE8);
  - the dark window background is a navy gradient (`drawable-night/bg_window.xml`);
  - `card()` draws a 1dp `glass_line` edge and has a slightly larger radius;
  - in the dark theme the primary button is a #60A5FA → #93C5FD gradient.
- Cards stay opaque (surf), not real blur: View-based screens would need RenderEffect per card, which costs GPU time
  on older phones for a barely visible gain over a gradient behind solid navy cards.
- The car side (launcher, desktop on the head unit) is not changed in this decision.
- All text/background pairs keep a contrast ratio of at least 4.5:1.

## Alternatives

- Real backdrop blur (RenderEffect) behind every card: rejected for cost, see above.
- Restyling each screen by hand: rejected; the palette and `Kit.kt` already reach every screen, and per-screen colors
  would drift.

## Consequences

- One place (colors + `Kit.kt`) defines the identity; new screens get the look for free.
- Screenshots in older issues and docs show the amber accent.
