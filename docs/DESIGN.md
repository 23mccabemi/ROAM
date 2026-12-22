# ROAM design

ROAM should feel like an app people already know how to use: a family locator's map and a messenger's chat. If someone needs an explanation, the screen is wrong.

## Principles
1. **Familiar first.** Three tabs: Map, Chat, Settings. Patterns people know beat clever ones.
2. **Calm.** Dark by default, soft greys, one violet accent, used for the main action and what's selected. Most of the screen has no colour except people.
3. **People are the colour.** Everyone has a colour: assigned at first, changeable in the profile. It's the same on the map, in lists and in chat.
4. **Icons and pictures before sentences.** Status is a dot, a tick or a few words. Explanations appear only when something needs doing.
5. **Red is for SOS and failures**, and small until there's an emergency.

## Building blocks
- Type is the phone's own font. Titles 20 to 28sp, text 16sp, details 14sp, times 12sp.
- Lists are rows with a round avatar or icon on the left. Settings are grouped in rounded cards.
- Main buttons are full pills, 52dp high. Floating map buttons are 48dp circles.
- Corners: 20dp for cards and sheets, 18dp for chat bubbles.
- No gradients (except the heading beam), glows, or outlines around cards.

## Map
- A person is a round bubble in their colour with their initial, and a tail whose tip stays on the true position.
- Bubbles that would overlap push each other apart with a soft spring, and the tail stretches.
- The selected person has a circle showing how far off their position can be. Nobody else does, or a crowd would be all circles.
- My bubble has a beam that shows where the phone is facing.
- A bubble pulses when that person is heard, and dots fly out from mine when something is sent.
