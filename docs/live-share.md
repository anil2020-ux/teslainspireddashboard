# Live share: plan (not built yet)

Work happens on `claude/live-share`. Nothing goes to `main` without Anil's yes, because `main` releases the app.

## In the app
- New "Share" button in the bottom bar.
- One named link per person (Sam, Andrew, Henry). Several at once. Cut off any of them.
- Shows who is viewing right now.
- "Sam wants to see you" popup with Allow and Deny.
- A viewer who shares their own location appears on the car's map, with the distance.

## Web page (no app, no sign-in)
- "Hi Sam, <active driver> is sharing their drive."
- Same map look as the tablet, 3D buildings, car in the chosen marker color.
- Tap the car: street address or place, coordinates only as a backup.
- Nothing is asked of the viewer by default.
- "Track me" button: asks for their location, shows distance and ETA. They can also choose to show it to the driver.

## When a link works
- While the ignition is on, plus 10 minutes after it goes off (last known spot).
- After that it shows nothing.
- Next drive: the old link offers "Request location". The driver allows or denies on the tablet.

## Open decision: how the link reaches the car
A. Free relay with a fixed address (recommended): web page on GitHub Pages, data through a free Supabase project,
   location encrypted with a key that is only in the link. Old links keep opening; the 10 minutes works.
B. Server on the tablet behind a free tunnel: the free quick tunnel gets a new address every start, so old
   links stop opening, and after parking away from the hotspot nothing can answer.
