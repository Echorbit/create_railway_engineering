# Changelog

## 1.21.1-beta.3

Trackside blocks got their own ponder scenes, carriages got identity plates, and block sections
stopped treating a train on the neighbouring road as an obstacle.

### Added

- **Ponder scenes for the Stop Marker, the Automatic Point Machine, the ATC Unit, the Retarder
  Track, the Speed Section and the Train Gearbox.** Each scene shows the block where it belongs and
  states what the item name cannot: a marker is a name and not a brake, the point machine's lamp is
  dark only until a road is asked of it, the retarder is a limiter rather than a handbrake, a
  measuring section answers both as a redstone strength and as a reading over a link, and the
  gearbox distinguishes the face that takes rotation from the face that gives it.
- **Carriage plates.** A wall-mounted plate that travels with the car through coupling,
  uncoupling and blueprinting:
  - **One serial per car, unique to the save.** Serials start at `C000001` and are never reused.
    Several plates on one carriage share one identity; a rename on any plate updates the rest
    within 5 ticks. A car copied by a blueprint finds its serial already owned by the original
    sub-level and is issued a fresh serial shared by all of its plates.
  - **Custom carriage name.** The plate shows the serial by default; once the carriage name is
    set, the plate shows the name and hides the serial. Clearing the name restores the serial. A
    named name tag writes the name directly and is not consumed.
  - **Editable finish with live preview.** The settings window edits the name, lettering colour,
    size (50%-150%), bold, italic, face colour and border colour. Colours can be picked from
    swatches or typed as six-digit RGB hex. The plate itself is drawn by a block entity renderer,
    so the rim, enamel, rivets and styled text change per car.
  - **Consumers.** Goggles report the serial, name and position; the ATC unit's consist list uses
    the plate name for trailers that have no driver's desk.
- **Physical wheel-on-points interlock for point machines.** While any bogey is within 3.5 blocks
  laterally and 2.5 blocks vertically of the points, the machine refuses to move the switch and
  lights its fault lamp instead of working the points under the train.

### Changed

- **Block sections follow physical projection.** A train's clearance is now measured to the
  polyline of its planned route rather than to the nearest sample point, and lease claims are
  separated from physical occupancy. A wheel on a foreign road blocks a plan only when it projects
  onto the planning train's own corridor (within 1.5 blocks laterally); trains on an adjacent track
  are skipped when matching the bogey's section to the planned section.
- **Train gearbox faces corrected.** The output face was rendered on the wrong side because its
  blockstate quarter-turns were reversed; east/west turns now match the model, and the ponder text
  names the input and output faces explicitly.
- **Create's borrowed scenes are refused per entry, not per item.** Create registers its three
  track-laying scenes against every track material, so all six of this mod's track blocks carried
  them. A per-item refusal would also have refused this mod's own scenes on the same blocks, so
  the filter now drops the entries registered by another mod - which is exactly the set Create
  lends.
- **ATC consist panel centred horizontally.** The consist detail window moves from the left edge
  to the horizontal centre of the screen; its vertical position is unchanged, and hit-testing uses
  the same rectangle.

### Fixed

- **False held section ahead on a parallel road.** A train on a neighbouring track could occupy
  the section ahead and hold a train whose own road was clear. Clearance now uses segment
  projection and corridor filtering, and an obstacle is ignored when its bogey belongs to a
  different section from the planned point.
- **Point machine silently dropped requests.** Removing the target clamp lets the machine reject an
  impossible request through the faulty lamp instead of silently substituting another road. The
  road lookup on a path was also reading past the end of a three-letter path.

## 1.21.1-beta.2

The Stop Marker had no recipe, which made it the one block a survival railway could not build. It has
one now, and nothing else in the build changed.

### Added

- **The Stop Marker can be crafted.** A station and a length of track, shapeless, makes one - the
  cheapest honest cost for a cast sign. It had no recipe at all, so a survival railway could only
  find the block in the creative tab and had no way to mark where a train should stand.

## 1.21.1-beta.1

The first build published outside this machine. Everything the mod has done so far is in it: a
console that commands rather than transmits, an automatic unit that plans against Create's own
track graph, block sections and routes that keep two trains apart, point machines that throw a
turnout and then say which road the rails are actually on, and a run record that writes itself
out when a train leaves its plan.

It is a beta because the automatic side has been proven on one railway, by one driver, in a yard
with five turnouts. The parts that decide are new, and those are the parts that will be wrong
first. A console placed by an earlier build is the same block here; nothing else about a saved
world is a promise.

### Added

- **A held train says which of the four things is holding it.** "Held" was one word for four waits:
  a point machine on the plan set against it, a turnout nobody drives, a route that belongs to
  another train, and a block section that has not been given up. The four are a different walk from
  the cab each time - throw the points, place a machine, wait for the other train, wait for the
  section - so the automatic line on the window, the goggle panel and the run's own record now name
  the one that applies. The order they are tested in is the order of the fix: what is wrong on the
  rails in front of the train first, what is wrong with the paperwork after.

- **A unit holds its own speed limit for the automatic side.** The controller's ceiling used to be a
  constant - seventy-two kilometres an hour, which is line speed for the stock this mod is built
  around - under the locomotive's own rating. "What this railway is laid for" is a property of the
  railway, though, not of the mod: a yard shunt, a rake of empties, a line whose curves were built
  for a third of line speed all want a lower number, and the person who knows it is standing at the
  desk. Right-clicking the drive button on the unit's window walks the ceiling through 40, 60, 80,
  100, 120 and 140 km/h and back to the default; the value is printed in the button's tooltip, in
  the action bar when it changes, and at the top of a run's record. The two ceilings never fight:
  the handle cannot give more than the locomotive, and the locomotive is not asked for more than the
  unit allows.

- **The point machine is drawn as a point machine.** The old model was a box the size of a fridge
  with a lever stuck to one side - readable as "a machine" and as nothing more specific, and the
  loudest thing about a working turnout. It is now a trackside turnout motor: a concrete plinth, a
  long low cast housing with a bolted lid that overhangs it, the action rod and the thinner
  indication rod reaching out of the facing side towards the points with their pinned heads, a
  number plate on the side a person walks up to, a cable box at the far end, and the indication lens
  sunk into a housing on the lid where a driver standing over the machine reads it. The collision
  shape follows the new geometry, and the rod still leaves on the face the machine points at, so the
  model answers "which way is this aiming" without a tooltip.

- **A run keeps its own record, and a train that leaves its line writes it out by itself.** A train
  that deviates has already stopped by the time anybody can walk to it, and the switch that took it
  off the plan is behind it: what happened twenty ticks earlier is nowhere in the world, so the unit
  now keeps it - every tick, for the last half minute, with a note at each switch it passes carrying
  the road that machine was told to hold, the road it reports, and the direction the plan wanted
  there. The record is written to `logs/create_railway_engineering/` when a run ends off its line, or
  when the road has been closed at a switch for five seconds - long enough that another train's
  lease would have lapsed - and the path is said in chat to whoever is near. `/create_railway_
  engineering trace` writes it out on demand and prints the tail and the last notes.

  `/create_railway_engineering trace switches` is the other half: every point machine near the plan,
  with its points, its box, its target road, the road it reports, and whether the rails agree with
  the plan there. Three failures look identical from a moving train - a machine that never found its
  points, a machine whose points are on somebody else's line, and a machine holding the wrong road -
  and only the last of them was ever visible.

- **A plan now offers several ways there, nearest first, and turns the train round only as a last
  resort.** A destination reached through two junctions is a choice, and a driver who could not see
  it was one who took the long way round through the yard for years. Pressing the plan button now
  answers with up to three ways, listed beside the map with their lengths; clicking one makes it the
  plan the automatic side drives. The ways that would have the train leave along the end behind it
  are offered only when the end it is facing leads nowhere, are marked in amber, and sort last -
  a rake is not a car, and reversing one needs a clear stretch as long as the train, which is exactly
  what a yard does not have. Alternatives are found by penalising the track an earlier answer used
  and searching again, so a second way that shares its first mile with the first - which is most of
  them - is still found.

  The search also had its starting cost measured from the wrong end of the piece of track under the
  train: a train standing a quarter of the way along a piece was charged a quarter of it for leaving
  forwards and three quarters for leaving backwards, when the truth is the other way round. On a
  network of long pieces that was the difference between the nearest way and the emptiest one.

- **The window's map is no longer a field of marks, and its buttons are no longer a row of boxes.**
  Empty block sections were drawn as a square each, which laid a wall of grey along every line and
  hid the line under its own bookkeeping; they are now not drawn at all, and the legend no longer
  offers a colour that is never on the picture. Point machines at a zoomed-out scale are a dot
  rather than a cross, since a yard's worth of crosses is a field of crosses and the state is read by
  zooming in. The nine buttons became three groups: the commands that move the train are larger, on
  the left, and drawn bright only when they would do something; the window's own panels and the
  framing controls are smaller on the right, split by a rule, and a panel that is open keeps its
  button lit. The footer lost a row - the picked station now rides on the plan's line - which is the
  room the list of ways is drawn in.

- **A running train keeps its own ground loaded.** Automatic operation no longer stops the moment
  the last player walks out of sight: while the unit is driving it holds two kinds of ticket - a
  Sable keep-alive ticket for every car of the consist, and a chunk ticket for the world under the
  wheels - and hands both back when the run ends, when the block is broken off, or when a unit
  comes back from a restart with no run to keep. Without this, a car unloaded when its chunk left
  the simulation distance, and the controller went with it: the train stopped wherever it was and
  waited for somebody to come back.

  The world tickets are placed chunk by chunk over the consist's own footprint plus a short stretch
  ahead of the direction of travel - the stretch growing with speed - because the alternative, one
  square ticket sized for the longest train, loads several times the area a train needs and still
  leaves the ends of a long one in unloaded chunks. Sable's ticket is the one that survives a
  restart: it is saved with the level and re-loads the car from it, and the unit lets it go on its
  next initialise if there is nothing driving. What the unit is holding is printed on the automatic
  line of its window, on the goggles, and in the probe.

- **The unit's map shows the points and the block sections.** A cross marks every point machine
  inside the picture, in the three colours of the machine's own lamp - green where the points stand
  where they were asked to, red where they do not, quiet grey where nothing is held - so a driver
  reading the box and a dispatcher reading the window are looking at one fact. A chip marks each
  block section with its number, in four states: free, held by this train, held by another, and
  granted to this train and still empty. A legend names both rows, because green and amber already
  mean a station and a route on this map.

  Positions travel with the picture, which is re-cut as the train moves; the states travel on their
  own channel five times a second, and only when they differ, because a switch changes when a lever
  is pulled and a section changes with every wheel - neither keeps to the picture's clock. Chips
  appear only once a block is wider than a chip: a yard has more sections than a zoomed-out picture
  can carry, and a field of marks is less use than none. Switches stay at every zoom.

- **An automatic point machine can be aimed at its switch, and it now says so.** Right-click a SimuRail track
  switch (or the rails over the points) with the machine in hand to choose the turnout, then place
  the box; a sneak-right-click skips the choosing. Pressing the box with anything in hand walks it
  through its roads, so the machine's own item no longer tries to build a second box on top of it.
  The goggle panel reads the machine's real state: a plain block entity sent nothing to the client,
  so a machine that had just reported "bound" went on claiming it had no switch within eight blocks.
  The block is named the automatic point machine, which distinguishes it from the track switch it
  drives rather than naming both of them the same thing.

- **The gearbox has a clutch worked by the reverser.** A centred handle previously cut only the
  output speed: the block stopped generating, but continued to republish the upstream capacity
  downstream, so the two networks stayed joined through the budget. An open clutch also reports zero
  capacity, separating them in speed and budget alike; a stop marker's cut opens it for the same
  reason. The panel names the state and the goggles explain a zero output.

- **A station with several roads is a list, one row per road, and the road can be changed without
  stopping.** A station of three platform roads used to answer with one way - whichever road the
  search reached first - so a train due on the second road could only be sent there by finding a
  station whose one answer happened to be that road. The station page now counts the roads under a
  name (the same name on more than one stop marker, within sight of each other) and lists each of
  them: the road's number of the count, its length, and whether reaching it means leaving along the
  end behind the train. Clicking a row makes that road the plan; clicking another while the run is
  already going re-plans the way without stopping the train, and a plan the run already agrees with
  is left alone rather than restarted from a stand.

  Two ways to one station are told apart by the marker they end at and the end they leave by, not by
  the junction that leads there: a second platform road is the same name further along, and the two
  ways differ only in which end of the train goes first.

- **The plate on the sleepers lies with the track, and only its arrow leans.** The overlay models
  this copies carry one baked indicator angle each, which is right on a turnout whose branch leaves
  at that angle and wrong on most: a branch here is four to seven degrees at one throat and thirty
  at the next, and turning the whole plate to face it laid a square across the sleepers. The plate
  is now one texture lying along the approach the way the rails do, with the arrow its own quad,
  aimed at the exact heading of the road the points are set for and tinted in that road's colour -
  the same three colours the hand-held overlay draws its roads in.

- **The console is two consoles now: one for a diesel, one for a train that has none.** The three
  keys added for the diesel - run, idle and stop - command a Create Diesel Generators engine over a
  frequency, and a locomotive whose rotation comes from a shaft, a motor or a source this mod does
  not know has nothing for them to command: a key that lights up and does nothing is worse than a
  key that is not there. The diesel desk keeps them and is now named the diesel locomotive console;
  the second desk - the train operating console - is the same desk with that one rank left out and
  the flat in front of the switch caps bare, which is where this console stood before the keys
  existed. Handles, switch caps, key switch, emergency button, instruments and settings page are
  shared: there is one block entity type and one menu, the block answers whether it carries the
  keys, and the model, the collision shape, the click volumes, the key lamps and the panel's last
  row all follow that answer. The diesel console keeps both its id and its contents, so a saved
  console is the same block it was.
### Changed

- **The train list says what an engine is doing, and separately what a click would do to it.**
  Both used to share one slot at the right of the row, so the word "Cut out" - the label of the
  button that cuts - stood where the state "cut out" would stand, and an engine that was pulling
  read as one already switched out; the 27% beside it then looked like a switched-out engine still
  producing power. The row now carries four columns: the car's name, the load, the state it is in
  (lead, in service, cut out, no drive) in that state's own colour, and - only where a click does
  anything - a switch labelled with the action instead.

- **The item descriptions use the terms the trade uses.** The blocks were described as they look
  rather than by the names their railway counterparts are defined by, which left the retarder's one
  defining number unnamed, the track circuit's boundary called a joint between two devices, and the
  point machine's two positions called left and right. They now follow the published definitions:
  the retarder's **critical speed** as the boundary between braking work and resistance work
  (TB/T 2460), the **track section** as the unit carrying occupancy detection for interlocking and
  blocking logic, bounded by **insulated joints** and shunted by the wheelsets (railway signalling
  vocabulary), the **point machine's** normal and reverse positions with locking and indication, the
  weighbridge's **bogie weighing** and the eccentric load it exposes (GB/T 11885), the **locomotive
  stopping mark** as one of the signal signs, and **lead**, **helper** and **double heading** as the
  regulations define them for a consist. Nothing about the equipment changed; only what it calls
  itself.

- **The automatic unit's icon is a lit console, not a black box.** Its item used the block model
  unchanged, and every surface that model shows in the inventory - the display glass, the map plate,
  the panel - is a texture with a brightness around fourteen out of two hundred and fifty-five. The
  icon therefore read as a featureless slab next to the cab's, which is carried by brass, steel and
  desk at four to ten times that. The unit now has its own item model, built the way the cab's is:
  the same stack of plinth, cabinet and desk, the map inlay under a brass frame, three brass keys,
  steel kick plates on both long faces, and a brass-framed display with a lit glass on **either**
  side, so the icon reads the same in the inventory and in the hand. The glass itself is a new
  texture, a dark glass with a route and three stations on it, at the brightness a screen should
  have.

- **The desk's map turns with the train, and the marker does not.** North-up on a thumbnail this
  size asks the reader to do the turn in their head at every curve, which is the one thing the
  picture exists to save them. The heading now always runs up the plate and the marker is a fixed
  arrow pointing that way. The sideways stretch went with it: a picture scaled 1.2:1 cannot be
  rotated without turning every curve into an oval, so the plate shows more railway to either side
  instead of stretching what it has.

- **The marker is red.** It was near-white, and the line the engine stands on is pale blue, so the
  marker dissolved into the track at exactly the place a reader looks first. Red is the hue the
  drawing had left: stations are amber or pale blue, the planned route is amber, the track is blue at
  two weights.

- **Position travels on its own packet, ten times a second.** It used to ride in the unit's update
  tag, which also carries the whole track picture and could therefore only afford to be sent every
  thirty-two blocks of travel - so the marker sat where the train had been and then jumped. A
  position is forty bytes, in floats rather than whole blocks.

- **One authority, one reverser frame.** The authority used to be a flag on every desk, repaired by
  an election that ran until exactly one flag was set. Two flags can disagree between ticks, and the
  repair picked the first end whenever it could not tell - so a driver at the Ⅱ end could lose the
  handles to a desk nobody was standing at, and a reload could hand them over again. It is now one
  end number kept by one desk on the locomotive (the first by coordinate, the same desk that already
  arbitrates which end is which), and every other desk derives its flag from it once a tick. The only
  writers are the three deliberate acts: taking the key, changing ends, swapping the plates - and a
  swap now carries the authority with the desk rather than with the number.

- **The reverser is one handle for the machine, read through two frames.** It used to be one per
  cab, which is how a change of ends handed the new driver a direction nobody had chosen. Sharing it
  verbatim is no better: the two ends look out at opposite ends of the engine, so the Ⅱ end's
  "forward" is the Ⅰ end's "backward", and a copied number would send the train out of the window
  the driver is not looking through. Each desk now carries a sign derived from its own facing against
  the Ⅰ end's - that end being the one the plates are numbered by, so the end a driver already trusts
  keeps the meaning it had - and only the hand-over to the gearbox is flipped. Throttle, reverser and
  brake all pass the same active-end gate; the far end reads and configures, and says so.

- **The station list is the network, not the picture.** It used to show the stations inside the
  captured radius, which are exactly the ones a reader can already see on the map - the list could
  not answer "how do I get to the yard two kilometres down the line", which is the question a
  timetable exists for. Every named station on the level is listed, nearest first, with its distance
  from the train on the row. One row per name: two markers on one station are two platforms of one
  place.

- **The station a reader picked is held by name, not by row.** The list is rebuilt whenever the
  picture is re-cut or the train moves, and an index into it points at whatever slide of the network
  now holds that place. A name is the one thing that does not move when the list underneath it does.

- **Which end a desk is, is now stored rather than computed.** It used to fall out of the desk's
  coordinate along the car, which is deterministic but is a fact about the blueprint and not about
  the locomotive: a player could not nominate the end that faces the headshunt, and mirroring a
  design renumbered every engine in the fleet. A double-ended engine now numbers its ends by the
  order the desks were placed - first one down is Ⅰ, coordinates breaking a tie inside one tick -
  and once the numbers on a car are a permutation of 1..n they are left alone, which is what lets a
  swap stick across reloads. Old worlds fall back to coordinate order and are frozen there, so a
  reload does not shuffle every engine's ends. `cab probe` prints both the stored and the computed
  end, which is what makes a wrong end diagnosable.

- **A resolved consist no longer outlives the press that changed it.** The consist is resolved once
  per tick and cached, because coupling cannot change twice inside one. A claim can: taking the train
  over wrote the claim, and the very next question - the panel redrawing, the unit answering the
  player who had just pressed it - was still told who drove *before* the press. Changing the claim or
  the authority now drops the cache.

- **The map says which line the train is on.** A yard has several roads in it, and at a hundred
  blocks across every one of them was the same weight: two parallel roads came out as two bars and
  neither of them was obviously the engine's. The road the train stands on is now drawn bright and
  wide, and everything else dim and thin, on the desk and in the window alike. The neighbouring road
  reads as a neighbour rather than as a mark in the wrong place.

- **The desk plate is a plate, not a Louvre.** Its top face borrowed the screen's texture, which is
  a dark field with a lighter line every other texel - right for the six-unit display it was drawn
  for, and ten raised-looking slats when stretched over thirteen units. The map now has its own flat
  dark plate with a slight gradient towards the edges.

- **The map's picture is the plate, edge to edge.** The drawing was inset by two tenths of a unit on
  every side to leave a bare ring of desk around it, and that ring was read - correctly - as the edge
  of the display: a railway ran across it and out onto the brass surround. The bounds now match the
  plate's own `from`/`to`, so the picture covers it and everything clipped to those bounds is clipped
  where the metal ends.
### Removed

- **The dispatch desk and the dispatch wall are gone.** Both were experiments that never became a
  thing a player could work with: the desk only relayed a wrench to a device that already has its
  own face, and the wall's drawing was never reliable enough to steer a railway by. The wall was
  also the only block whose removal hook had to load chunks, and that is what made quitting a world
  spin. The blocks, their items, models, textures, recipes, loot tables and packets are removed
  outright rather than hidden. What the wall was meant to show stays: block sections, the route
  table and the automatic side are untouched, and the unit's own window still reads them.
### Fixed

- **A turnout from Steam 'n' Rails is driven, not just watched.** That mod's switch is not Create's -
  Create 6.0.10 has no `TrackSwitch` class at all - and it is not a passive block either: an
  automatic switch re-reads its three exits every ten ticks and turns its blades to follow whichever
  exit the last train took, because in that mod a train is not expected to wait for points. A point
  machine threw its own points and left that switch alone, so the blades beside the sleepers could
  stand on one road while every lamp and every report named the other - and when that switch did
  turn, it turned to accommodate a train that had already gone the wrong way, which hides the fault
  instead of stopping the train. The machine now finds that switch by the throat node both sides
  agree on, reads the road its own state points at, and asks it for the road the plan holds; while a
  live request names that throat, the switch's own re-decision is refused. The request is the same
  two-second lease the selector reads, so a machine that stops renewing it hands the switch back and
  that mod steers it again. The goggle panel carries a line with the switch's own state, because a
  locked switch that a player turned by hand is a fact the driver needs, not one to paper over.

- **The track blocks no longer offer a ponder scene that is not theirs.** Create registers its three
  track scenes (placement, portal, chunks) against `TrackMaterial.allBlocks()` - every material in
  `TrackMaterial.ALL`, mapped to its block - and a `TrackMaterial` puts itself into that map from its
  own constructor, which is exactly what makes laying resolve a material back to a block. This mod
  registers six materials, so the retarder, the controlled retarder, the speed section, the weighing
  section, the section sensor and the stop marker all inherited those three scenes and a "hold W to
  ponder" line, each opening a stage of plain `create:track` that teaches nothing about the block
  held. The scenes are refused at the two doors they can enter by - `doScenesExistForId`, which the
  tooltip and `PonderUI` ask, and `getRegisteredEntries`, which the index lists from - and only for
  this mod's own ids that name a `TrackBlock`, so a scene written here later still shows.

- **The point machines are measured from their rails, at the height of the wheels.** Three numbers
  were answering the same question in three different ways, and two of them were wrong. A machine
  was "on the plan" when its *block* was within three blocks of the line - and a turnout's block is
  a box beside the sleepers, measured at four blocks from its own track, so every machine on a
  working railway was invisible to the train it was there to protect: the run recorded `switches=0/0`
  for six hundred ticks and drove no points at all. It is now measured from the switch's own node
  pair (`TrackEdgePoint.edgeLocation`), which is on the rails, with a six-block reach as slack for a
  graph whose nodes are coarser than the world. The turnout sweep was worse: the plan carries no
  height, so the caller handed it the unit's own block position - on a physicalised rake that is a
  Sable sub-level plot coordinate, 129, while the railway under the wheels is at -48. Nine blocks
  around 129 is nine blocks of nothing, and the record said `turnouts 0 on the plan` for a plan that
  runs straight through one. The sweep now uses the bogeys' height, which is the only position in
  this mod that is both on the train and in the world.

- **A turnout no machine drives is a closed road, not an open one.** Every question the automatic
  side asks about the railway ahead is asked of the point machines, so a turnout with nobody beside
  it is invisible - and invisible was being read as clear. That is how a rake ran at line speed
  through a set of points nobody was holding: every answer said "no machines here", which was true,
  and the controller took it as permission. The rails are now swept every ten ticks while a run is
  on, and a turnout the plan runs through with no machine on it stops the train at the approach. The
  count appears in the record, in the goggles, and in the reason the window gives for a hold.

- **A point-machine audit covers the whole plan, and the turnouts are named rather than inferred.**
  `trace switches` answered "no point machine near the plan" for a train stopped at mile five
  hundred and seventy-one, because the audit borrowed the running controller's reach - the first
  three hundred and eighty-four blocks - and the plan had been rewound to its start when the
  question was asked. The audit now reaches to the end of the plan, and it reads the machines out
  of the loaded chunks as well as out of the register, so a machine that never announced itself is
  still described (with `listed=no`). Both counts are printed: machines in the dimension, machines
  beside the plan.

  The bigger addition is `turnouts N on the plan, M with no machine`, followed by one line per
  turnout with its mileage and whether any machine drives it - asked of the rails themselves, since
  a plan through a turnout with no machine on it reports open from every other angle and ends with
  the train taking whichever road the points were left lying in. That is the failure that looked
  like "the point machine did nothing" for three rounds.

- **A machine that missed its announcement re-registers from its own loop.** Registration happens
  in `onLoad`, which can be reached before the block entity has a level; the answer there was a
  silent return, and a machine that missed that one moment stayed invisible to every train for the
  rest of the session. Saying where it is again once a serve period costs one map lookup.

- **A record now carries the plan and the path, so a divergence can be located instead of guessed
  at.** The file said the train left its plan at mile five hundred and seventy-eight, which is an
  event with no location: the two lines that matter - where the plan went next and where the train
  went instead - are both positions, and neither could be recovered from a mileage. The header now
  draws the plan as `pt x z` lines, every sample ends with the train's real `x z`, and the header
  opens with how many point machines the dimension has told us about and one `machine` line for
  every machine near the plan, giving the switch it drives, its distance along the plan and off it,
  whether it found its points, the road it was told to hold and the road it reports. Those five
  facts separate the three failures that all read as "the point machine did nothing": a machine that
  never found its points, a machine whose points are not on the plan, and a machine whose road the
  plan never asked for.

- **The direction probe no longer starves a train that is standing still.** The throttle it opened
  was written as the current speed plus two points, capped at twelve: at a stand - where every probe
  begins - that is two points for ever. Two points is enough to keep a rolling train rolling and
  nowhere near enough to start a heavy one, so the probe spent its whole window asking a stationary
  train to move very politely, gave up, and reported the train as having left its plan when nothing
  had moved at all and its offset had not changed by a centimetre. The throttle now starts at two
  points and grows to twelve over the window, and a probe that runs out of window without any travel
  ends as a stalled train - "traction applied but nothing moved" - rather than as a train off its
  route. The record's mode-change note also writes what the console's handles are actually holding
  beside what the controller asked for, because until those two are side by side a console that
  refused an order and a controller that gave a useless one look identical.

- **A record header can no longer take the server down with it.** The `start` line printed the
  block coordinate of the train with a floating-point specifier, and the accessor returns the
  coordinate as an integer: the first run that resumed from a save and tried to write its own header
  threw inside `String.format` and crashed the world on the tick it loaded. The coordinates are
  printed as integers, and the header is built inside a guard - a record is a diagnostic, and a
  diagnostic that crashes the server is worse than none. A header that fails is still written, in a
  reduced form, because a header that is missing is retried every tick and would turn one bad field
  into a crash per tick.

- **A switch a loop passes twice is driven for the passage the train is approaching, not the last
  one on the map.** A machine is one device with one pair of points, but a route can meet it twice -
  a loop, a branch run round and back - and the two passages can want the points opposite ways. The
  route recorded one target per machine, and the last passage written won: the train arrived at the
  first passage with the points thrown against it. Worse, both passages were counted in the road
  report, so whichever came second was against the plan for ever and the train was held at a switch
  that was in fact set for it - a train stopped by a closed road with nothing in the block ahead.
  Machines are now projected onto the plan at every passage rather than at the nearest one, each
  passage carries its own mileage and its own direction, the target applied is the nearest passage
  the train has not passed, and the road report asks about that passage only. A second train
  offering a route over the same machine is judged against the passage that train is approaching,
  so a loop's later reversal no longer refuses a road that is free now.

- **A train can no longer run its plan backwards for the whole journey.** The direction probe
  answered every disagreement by writing `-1` into the reverser, so a first guess of `-1` could
  never be corrected: the train set off along the plan the wrong way, lost mileage until its
  projection clamped at the start of the line, was declared off its plan six blocks later, and - if
  the run continued - did the same thing again every three seconds. Two things were wrong. A hint
  from the caller was treated as settled rather than as a first guess, so nothing ever measured it;
  and the measurement, when it did run, could only ever produce one of the two signs. The probe now
  tries a sign, compares the displacement against the plan's tangent, promotes the sign it tried on
  agreement and turns it over on disagreement, gives up after three turns instead of spending the
  run opening the throttle and putting the brake on alternately, and the caller's hint only decides
  which way the handle is turned first.

- **A plan is no longer drawn out of the back of the train.** The train's heading was offered to the
  route search whether it had been measured or read off the car's own axis, and an axis is a line,
  not an arrow: the pair of bogeys furthest apart gave a direction whose sense depended on the order
  the bogeys happened to be listed in, and half the time it was the wrong one. A plan drawn from the
  wrong end is a plan the train has to run backwards along, and the reverser hint taken from the same
  heading was wrong in the same direction, so the two agreed with each other and disagreed with the
  railway. Only a measured heading is used now; when there is none, both ends of the piece under the
  train are offered as ways, neither of them marked as a reversal, because a train that has not been
  seen to move has no behind.

- **The run record is written with a header even when the run began in another session.** A record
  started by a run that was already going when its chunk loaded had no `unit`/`plan`/`start` lines:
  the only thing that writes them is the moment the run begins, and that moment belongs to a desk
  that no longer exists. The timestamps in those files were relative to zero, which is how they were
  recognised. The header is now written by the first tick that finds it missing, and it carries the
  heading the plan was drawn from and whether that heading was measured or read off the axis.

- **`Double.MAX_VALUE` no longer prints as three hundred digits.** The block-distance column of a
  record uses the maximum double to mean "no block ahead"; printed with a format specifier it
  pushed every column after it off the line. It is written as `inf`, and the route-state column is
  labelled for what it is.

- **A point machine set by a route holds the road the rails actually have to take, not the road
  the route was pointing at ten blocks earlier.** The machine's target was decided from the plan's
  direction at a sample point up to ten blocks before the switch, and whether a machine was even
  asked depended on how far its box stood from the line: a box eight blocks off the rails fell
  inside one sample's reach and outside the next one's, so the same switch was driven on some
  approaches and silently skipped on others. On a curve of fifteen blocks radius, eight blocks out
  is forty degrees off the direction at the points - which is more than the angle between two roads
  of a turnout. The machine would then drive the switch the wrong way round and report itself
  clear, because it had done exactly what it was told; the train followed the rails onto the wrong
  branch and left its plan. Machines are now matched to the plan by the position of their points,
  and the target is decided by the plan's direction at those points.

- **Automatic braking is one application instead of a burst of them.** The controller's brake
  demand had two positions in practice - nothing, or the whole handle - because a floor put the
  smallest correction at a sixth of the travel and a gain saturated on two and a half metres per
  second of overspeed. It then fell back to nothing the moment the train was inside the release
  band, where the throttle was already waiting, so the drive pulled a train the blocks were still
  holding. The demand is proportional and gentler now, the handle travels to it at a finite rate,
  and the throttle is only released once the brake has actually come off. The bogey's brake
  override is also released explicitly rather than left to expire: it is a lease a couple of ticks
  long, and a desk that merely stopped writing it kept braking while the throttle was open.

- **A track walk that fails no longer wipes the map.** Create rebuilds its graphs while track is
  laid, pasted or loaded, and a walk that runs into the rebuild throws. That was reported as an empty
  picture, which the unit pushed to its glass and to every open window, leaving the map blank for the
  next five seconds. A failed walk now keeps the picture already drawn, and the retry is a second
  out rather than every tick.

- **A point machine is aimed, not left to guess.** The box used to sweep eight blocks for a switch
  and adopt the nearest one, which is a guess: a player who read "no switch within eight blocks" had
  nothing to act on, and one with two turnouts in reach could not say which was meant. It is now
  chosen first and placed second, the way SimuRail's own track switch works: right-click that switch
  - or the rails over the points - to choose it, then place the machine, and the choice travels on
  the stack so picking the box up does not lose it. A chosen switch is not held to the eight-block
  reach; a sneak-right-click skips choosing and falls back to the sweep for anyone who would rather
  build first and aim later.

- **A locomotive can be cut out of the train pipe, as well as out of the drive.** Traction isolation
  made an engine into a wagon; a real machine has a second, independent switch that takes its brake
  out of the train pipe, and the two combinations are both wanted - a unit with a seized brake is cut
  out of the pipe and may still be wanted for power, and a dead unit being ferried wants both. The
  train list therefore carries a second switch per row, its own column and its own caption, and the
  brake is skipped for that car: the lead's handle is a demand refreshed onto every bogey each tick,
  so a car it no longer reaches simply stops being braked. Isolating is refused while the train is
  moving - cutting a brake at speed spends stopping distance the driver has already used up - while
  restoring is always allowed, because it only ever adds brake. "A dragging brake is the usual reason
  a fitter cuts one out on the move" is not modelled: a lapsed override is a released brake, not a
  stuck one, so the interlock has nothing to make an exception for.

- **The train list names its columns.** One word pinned to the panel's right edge named nothing:
  with four columns of figures the reader has to be told which figure is which, so each column now
  carries its own caption above it - load, state, power, brake - and the two switches sit under the
  ones they throw.

- **The dispatch wall now reads as a station diagram, not a projection.** It drew the rails where
  they are, only rotated, which made a yard sitting at an angle a staircase and a curved approach a
  wobble. Nodes are now placed on rows: their offset from the principal axis is clustered, the rows
  are spaced evenly, and every rail is drawn between its two ends, bent through a 45 degree diagonal
  when its ends sit on different rows - so two parallel roads stay two parallel lines and a
  crossover reads as a crossover. Points are numbered odd from one end as a signal box numbers them,
  each block section carries its number on the longest piece of track that belongs to it, and a
  station is a yellow nameplate instead of a floating word. Free track is pale rather than green:
  on a panel green is a signal aspect, and a plain section of line has not been through one. Rows
  share when the network has more roads than the wall has room for, so a dense yard compresses
  instead of collapsing into a smear.

- **A picture can no longer be built entirely out of coordinates the panel cannot draw.** Every
  point - rail ends, machines, stations - is clamped into the diagram band, and a machine or a name
  further out than the band is dropped rather than pinned to the edge; an empty picture now means a
  picture with no railway, and the client says so in the log with the size, title and edge count it
  received instead of leaving a blank panel with a correct title above it.

- **The gearbox panel answers three questions it used to leave open: what the source is carrying,
  how much of its rated power is being spent, and how fast the drive line can actually go.** The
  supply row reads the stress already standing on the source's own network and the capacity it can
  give - and the first figure deliberately excludes this train, because the gearbox declares no
  stress impact, so anything on that figure is the source's other work and is the only reading that
  answers "is the engine already busy". The power row is torque times shaft speed against capacity
  times the shaft ceiling: a drive line at high torque and low power is slow - starting, climbing, or
  held by something that is not the rating - while low torque and high power is running light at
  speed, and the two figures together are what distinguishes a weak engine from a loaded one. The
  third row is the speed the driveline can reach, computed from two config values rather than
  guessed.

- **The console's rated speed is now computed from the driveline by default.** Speed is commanded as
  a shaft speed - SimuRail sets an axle's target speed to the shaft speed times a fixed factor - so
  the top speed of a locomotive is a property of the driveline and owes nothing to the engine's
  stress: stress is torque, and torque buys acceleration, gradient climbing and the ability to start
  at all, but never a higher top speed. The rating is therefore the shaft ceiling times that factor,
  clamped to the panel's range; with Create's 256 RPM and SimuRail's 0.25 m/s per RPM it reads
  230 km/h, where the old default of 216 was simply a round number. Dragging the slider writes a
  manual figure and the word at the start of the row reports which is in force; pressing it hands the
  plate back. A world saved before this change adopts the computed rating on load, because the old
  number never matched its engine either.

- **A dispatch wall: screens that join into one panel and run the railway from it.** The desk
  answered one device at a time; a dispatcher needs the whole railway at once. Screen cells placed
  side by side and on top of each other now join into one panel with no controller block, the
  bottom-left cell of the rectangle owning the picture and every other cell drawing its own slice of
  it - which is the only arrangement that survives a wall wider than a chunk section, because the
  cell holding the picture would otherwise be culled while its neighbours were still on screen.
  The panel draws the railway nearest to it as a track diagram rather than a map: the network's own
  geometry is projected onto its principal axis and straightened into rows, so parallel roads are
  rows and a crossover is the diagonal between them, the way an interlocking panel has always been
  drawn. Track is coloured by what its block is doing - pale free, red occupied, amber reserved for
  a granted route - and switches are drawn at their machines as numbered points, coloured by which
  road they hold.
  Trains are bars with their numbers, and the footer names the selected one and its state. A click
  is answered on the picture itself: a train selects, a switch is thrown, a station name plans a
  route there and starts the run, and the two buttons start and stop the automatic side. Deleting
  the corner cell re-elects it, so the wall repairs itself. The picture is sent when the track
  changes, the moving part four times a second.

- **A route is granted whole or refused whole, to one train at a time.** Block sections answered "is
  the track ahead occupied", a braking distance at a time - which is right for safety and wrong for
  ownership: two trains meeting on a single line each claimed the piece the other needed and neither
  moved. A plan is now offered to a route table before the run starts, as the two things a route
  actually is: the chain of blocks it runs over, and the position each switch on it has to hold. The
  answer is all or nothing. A granted route writes the train down for every one of its blocks at once,
  so the next train is held at the entrance of its own line rather than in the middle of the argument;
  a refused one names the block that stood in the way and does not start the run at all. The switches
  are driven to the road the plan needs, by comparing the plan's direction at each machine with the
  three roads the switch really has. A route is a lease, renewed from the unit's tick loop and given
  back when the run ends, so a railway whose owner has gone is free again in five seconds. The window
  prints "line held" or "blocked at S7" beside the plan, the unit's goggles print the same,
  and a new `routes` probe lists every granted route and its blocks.

- **The railway is cut into block sections, and each one is given to one train at a time.** Point
  machines answered half of the question a train must have settled before it moves - is the switch
  set for me - and nothing answered the other half, so two trains that agreed about every switch
  still met head-on in the middle of a single track. The line is now partitioned the way a railway
  has always partitioned it: between junctions, and at every landmark lying on the rails (a signal
  boundary, a station, an observer, a stop marker). Nothing has to be placed to get this; it is read
  off the track graph. Occupancy is read from the wheels, so it holds for a train with no schedule
  and no driver, and a claim is a lease renewed every four ticks and dropped by itself - a train
  that stops or unloads stops holding the line without anything having to notice. A train under an
  automatic unit claims only as far as it could still stop at its present speed, which is what keeps
  a moving authority from seizing a whole single track, and treats a section that is somebody else's
  exactly like a switch set against it: brakes to a stand in `HELD`, without ending the run. The
  unit's goggles name the block under the train and say whether it is clear, held by this train or
  occupied by another, and a new probe prints the partition under the caller for a bug report.

- **A point machine holds a switch where a route put it.** A SimuRail switch is a block: a player can
  throw it, redstone can throw it, and neither is prevented while a train is approaching - there is
  no lock for a switch in this game. The machine beside it does the next best thing. Told which road
  is required, it drives the switch there, reads the position back four times a second, and drives it
  again if somebody has moved it since: a soft lock, which is the strongest thing available. Its lamp
  is the indication a driver reads - dark when no road is held, green when the rails agree, red when
  they do not, including when the road asked for was never laid. It binds the nearest switch within
  eight blocks by position, so it survives a save and finding it again after the points are moved.
  A train running under an automatic unit asks the machines along its route once every four ticks and
  brakes if one is set against it, without ending the run - a new `HELD` mode, printed in amber.

- **The picture is cut to fit the window, not to a fixed radius.** Every capture used to stop at two
  hundred and fifty-six blocks while the window could show eight hundred across, so the track ended a
  third of the way to the edge and read as the railway having been lifted. The window now says how far
  it can see - its own diagonal plus a margin - and the picture is cut to that, up to a thousand
  blocks; the segment budget follows the reach instead of being a flat six hundred and forty. The
  zoom floor drops with it, so the reader can now look further out rather than being stopped at the
  edge of the bytes.

- **A unit that is not on a car says so.** `NO_CAR` joins the states: a console is beside it, but
  there is no bogey under it. The same check stops the unit from putting the block's own position on
  the map - in a sub-level that is a plot coordinate which never moves, so a marker that did not
  follow the train, and an arrow that never appeared, both looked like faults in the map rather than
  in the mounting.

- **A stop marker is a place again, not a brake.** It used to run a deceleration curve and hold any
  train that came within two hundred blocks, with the train's traction cut so the two could not
  fight - which made every platform stop board a red signal. Passing a station meant walking back to
  release it, and a second train on the same approach was stopped whether or not anybody wanted it
  stopped: the mark had been given the timetable's job. It now carries a name, a place, and the road
  of the station it stands on. Stopping is the route's business (the automatic side brakes to the
  mark it is routed to) or the driver's. The deceleration steps and the sneak-to-release gesture went
  with the brake.

- **The window tells the driver what is coming up.** Within two hundred blocks of a named stop, the
  console puts a line across the top of the screen: the station, which road, and how far ahead it is.
  The distance is the projection onto the train's own direction of travel rather than a radius, so
  "133 m" means ahead and not "133 m in some direction"; the colour goes from white to amber to red as
  the platform arrives. Only the player at the console that sent it sees it - several trains can be
  running, and a notice belongs to the one the reader is standing in.

- **The train's name moved to the automatic unit.** A train number belongs to the consist: every
  engine in it reports the same one and a dispatcher looks the train up by it. A consist has two
  consoles and one name, so whichever console a player happened to be standing at was the wrong place
  to set it. The unit already knows the whole consist, so the name is set on its window: press the
  name in the title row, type, Enter. The console still shows it, as a read-out.

- **The unit's screen is configurable.** What it says, how fast it scrolls and what colour it is - a
  new panel on the window, three settings that are always sent together. Left empty, the text falls
  back to the consist's train-number strip, so a unit nobody has configured still reads the right
  thing the moment its train is coupled up.

- **The picture covers four times the ground.** The capture radius went from 128 to 256 blocks and
  the segment budget from 160 to 640, and coordinates are now one-block shorts rather than bytes
  scaled to the radius. On a window zoomed out to four hundred blocks this is the difference between
  a railway that stops a third of the way across and one that runs off the edge, which is what a map
  is for. Edges are also sampled at a two-block chord instead of six, so a curve reads as a curve.

- **The map lies on the desk.** The glass keeps the train-number strip; the picture of the track
  around the train moved down onto the desk top, which is the largest surface on the machine and the
  one a driver already looks down at. It is drawn on a plane turned a quarter about X ahead of the
  glass's own transform, so its normal faces up and its "down" points at the driver; it is fitted to
  the desk's depth and then stretched across, because the desk is wider than it is deep and a
  railway is a long thing. Pressing the map opens the window - that is what "show me more" means
  when the thing being pressed is a thumbnail. The picture stops short of the brass lip, which
  stands proud of the desk and would otherwise cut its far edge off.

- **The unit fills its cell sideways.** The cabinet, the desk and the housing used to stop six
  tenths of a unit short of either edge, which is a box's worth of air and, next to a console, a gap
  wide enough to see the carriage behind it. They now run to the cell edge less a hair - a hair, not
  flush, because two of these side by side with coplanar faces resolve as flicker. The roof grille
  is gone: it stood over the glass and cut the top off the number strip.

- **Stations on stop markers.** A marker has always known how to stop a train on itself; it had no
  name, so a route could not refer to it. Naming it with a name tag now also puts a `station_point`
  on Create's track graph - a station that is a name and a place, rather than a `GlobalStation` built
  around assembling a `Train` that a physicalised rake can never be. The point is re-placed once a
  second if the graph has been rebuilt underneath it, and taken off every graph when the marker is
  broken. The point type is registered from its own static initialiser and touched from the mod
  constructor, because Create looks a saved point's type up by id while loading the network - a type
  registered later is dropped without an error.

- **The ATC unit.** A cabinet that stands against a console, one per locomotive, where the automatic
  side will live. It has no handles: the console keeps writing into the gearbox and the unit will
  write into the same one on the driver's behalf. It reports its own state instead of refusing to be
  placed - `wired to a console`, `no console beside it`, `this locomotive already has a unit` - so a
  unit put down in the wrong place says what is wrong with it. Empty hand and the goggles both read
  that state.

- **The lead can be set from the unit.** Pressing an ATC unit with an empty hand puts its locomotive
  in charge, through the same checked path as the key on the console - throttle at zero, reverser
  centred, train standing - and moves the authority to the end the unit stands beside. A unit on a
  helper refuses: the rule is that a helper's unit is worked *by* the lead, not that it can promote
  itself, and two boxes deciding on their own is the disagreement the one-lead rule exists to stop.
  The unit reports what it became: `driving, authority at this end`, `driving, authority at the other
  end`, `helper, under L000001`, or the state it is stuck in.

- **The unit has a screen instead of a cabinet front.** The model is now the console's desk with a
  display where the instruments were: a train-number strip that scrolls behind the bezel, and the
  railway underneath it. The strip is cut glyph by glyph rather than clipped, because a block entity
  renderer has no scissor without taking over the frame - so a number is placed only when it falls
  inside the glass and the panel reads as a flap display. Both halves are drawn from fields the
  server resolves and mirrors; the client has no track graph and no coupling graph, and can work
  neither out for itself.

- **The track around the unit, on the glass and in a window.** The server walks Create's track graph
  five times a minute and sends the edges near the unit as flat segments, quantised to a byte each
  and captured through `TrackEdge.getPosition` so that curves are sampled rather than cut into their
  chords. Edges are taken nearest first: 128 blocks of radius holds more track than the budget for
  the glass, and the yard the engine is standing in is worth more than the far end of the line. The
  lower half of the screen fits that picture to whatever track was actually found; pressing the
  glass opens a window with the same picture at a larger size, a list of the stations on it, and the
  train's own position sliding across it while the picture stands still. Stations come in two kinds -
  this mod's stop markers and Create's - and are drawn apart because they are different promises
  about where a train can stop. Nothing on the client reads a graph or asks a block entity anything:
  the picture and the station list arrive in the packet that opens the window, and only the moving
  parts travel in data slots.

- **`/create_railway_engineering cab swap`.** Exchange the two ends of a locomotive, so the Ⅰ end is
  the one the number plate is on rather than the one the coordinates happen to put first. Gated like
  a change of ends: driving locomotive, throttle at zero, reverser centred, train standing.

- **The train is drawn as an arrow, and its length as a band.** A cross said where the engine was and
  nothing about where it was going; the direction of travel is now measured from two successive
  positions and drawn as a triangle, cased in dark so it survives crossing a bright line. Behind it
  runs one band per car: a car is a rigid sub-level, so the segment between its two outer bogeys is
  where it actually stands on the rails, and the run of bands is the difference between "a train is
  here" and "this much of the line is taken". Both are on the desk and in the window.

- **Routing from the ATC window.** A destination chosen from the station list is now planned against
  Create's track graph: an A* over graph nodes, weighted by track length, honouring the graph's own
  turn rules, and seeded from both ends of the piece of track the train is standing on so the plan
  begins under the engine rather than at the nearest joint. The answer is a polyline with its length,
  edge count and turn count; it is drawn over the picture in amber, the camera frames it, and the
  reader can pan past the captured radius along it. Four refusals are told apart - no track here, no
  station by that name, no way through, and a search that ran out of budget - because they are four
  different things to go and fix. A route is a plan, not a drive: what follows is the automatic side
  writing into the gearbox.

- **The plan drives.** A fourth button on the window hands the lead console's handles to the unit,
  which then works the throttle and the brake it shares with a person: it follows the planned line,
  holds a braking curve to the end of it, and stops there with the brake on. The line, the length
  and the stop are the same objects the picture draws - the plan and the drive cannot disagree
  because there is only one plan.
  - **The speed policy is a braking curve, not a timetable.** Fast until the distance left is worth
    less than the speed being carried, then a square root towards zero, capped at seventy-two
    kilometres an hour or the locomotive's rating, whichever is lower. It is written as a limit
    rather than a target, so a train already slower than the curve is never asked to speed up to
    meet it, and the whole run is one policy instead of a cruise and an approach that have to agree.
  - **Which way is forwards is learned, not assumed.** Nothing in the world states which reverser
    position moves a locomotive forward: the sub-level's pose, the console's facing and the shaft's
    sense are three separate conventions. A train that has already rolled answers it - the direction
    it went is what that handle position produces - so a run that starts while moving takes the
    answer from the movement. A train that has never moved is probed: the throttle is opened a
    twelfth of its travel, the mileage is watched, and if the train went backwards it is stopped,
    the reverser turned round, and the run continues. A metre of motion the wrong way is a cheaper
    answer than a wrong guess at speed.
  - **A hand on a lever outranks the box.** Touching the throttle, the brake, the reverser, the key
    or the red button drops the automatic side and it stays dropped; a console left saying
    "driven automatically" would refuse its driver and leave a train nobody is driving. The same
    goes for the authority moving to the far end, the console being broken off, the gearbox leaving
    reach, and the plan being cleared or replaced - each is reported on the panel by name, because
    they are four different things to go and fix.
  - **A run that cannot move is reported, not repeated.** Ten seconds of asking for speed with
    nothing happening becomes "asked to move and not moving", which is what a missing power source,
    a slack drive line or a brake left applied all look like from the controller's side. Drifting
    six blocks off the plan and a stop marker cutting the traction end the run in the same way,
    with the handles left where the controller put them.

- **A rake with no call sign can be told from the next one.** Cutting a train in two leaves the
  back half unnamed, which is correct - a standing rake is not a service - but every screen that
  named it then looked the same on both halves: the panel said "no number", the window's title said
  "unnamed train", and the strip printed "?" for each engine and then folded the repeats away, so
  two unnamed rakes standing in one yard read as one. All three now name the rake by the lead
  engine's locomotive number, which is unique in the save and never reissued, drawn dim so it is not
  mistaken for a call sign; the strip no longer deduplicates it, because that deduplication is for a
  call sign that belongs to a train and would hide a machine that has its own.

- **A train number belongs to the train, not to the engine.** The number was derived per cab from
  that engine's own number, so two coupled locomotives each announced a different train - one rake,
  two call signs, on the plate outside the cab, on the unit's strip and in the window's title. The
  lead now hands its number round the consist exactly as it hands its name round, which is what the
  number always meant. Cutting a train in two follows the same rule and the railway's: the half with
  the lead in it carries on under the old number, because a pick-up goods works its stations all day
  under one number however many wagons it drops, and the half behind it is a standing rake with no
  number at all until a desk takes it - it then settles one from its own locomotive, and reads on the
  panel as "no number" until something gives it a real one. Nothing invents a temporary number: on a
  railway "temporary" is a designation issued against a path in the timetable, not a string a system
  makes up to fill a field.

- **A dispatch panel no longer turns shutdown into an endless chunk churn.** The cell rescan on
  removal read its neighbours with `Level.getBlockState`, and that read runs from
  `LevelChunk.clearAllBlockEntities` inside `ServerLevel.unload`, reached from the shutdown drain on
  the server thread. A neighbour in a chunk that was not loaded made the server thread ask itself
  for that chunk; loading it evicted another one, whose unload asked for the neighbour again, so the
  process spent minutes loading and unloading chunks at full CPU while the log stood still at
  "Saving worlds". Every such read - the wall scan, its corner and facing lookups, and the removal
  rescan - now goes through the chunk source and returns "no cell here" instead of loading a chunk.
  The unload guard added earlier is still there for the queue itself, but it was only ever half the
  story: this was the loop underneath it.

- **"Save and Quit to Title" can no longer hang on a stuck chunk unload.** Vanilla ticks the chunk
  source during shutdown with a supplier hard-coded to "there is time", and the unload drain then
  polls its queue without a limit; a task whose chunk is not yet ready for saving re-queues itself,
  and because the holder's save future is already complete the re-queue runs inline - poll, not
  ready, poll again - on the same thread that the chunk needs in order to become ready. One such
  chunk stopped the shutdown dead at "Saving worlds", before `saveAllChunks` (which runs after the
  drain) had written anything, and the process had to be killed. The drain now handles a bounded
  number of tasks per call, so the tick returns and chunk work progresses between passes, and if it
  stays saturated the remaining queue is abandoned with a warning so the shutdown reaches the save.

- **The map no longer draws a road along its own frame.** Every coordinate was clamped to 256
  blocks, a leftover from the byte-per-coordinate layout that predated the signed-short one. A window
  that asks for a 664-block view has segments out to 332, so a quarter of the picture collapsed onto
  the line at 256 and was drawn as one long straight line running down the edge of the map,
  connecting nothing. The clamp is gone - the picture's own reach bounds the values and a short holds
  them - and the layout version is bumped so a picture saved with the bad positions is not read back.

- **A consist is listed from the locomotive back, as a train list is.** The order came from whichever
  end the desk's facing happened to point at, so a locomotive at the head of its train could appear
  on the last row, under the wagons it was pulling. The working locomotive belongs at the head of a
  train and, with two working, the first one is the one in charge, so the walk now starts at the lead
  whenever the lead has at most one car coupled to it - in that case its end is the head by
  construction and no facing needs to be trusted. A lead coupled in the middle of its rake still
  falls back to the geometric order.

- **A wall with a picture on it no longer takes the game down.** The renderer took the quad batch's
  vertex writer once and kept it for the whole cell, but a label has to be drawn after the shapes it
  sits on, which means ending that batch mid-frame. The writer is dead from then on, and the next
  shape drawn with it - the AUTO button, always the first thing after the footer text - threw
  `Not building!` straight out of the block entity renderer, which is fatal to the frame. Each shape
  now asks the buffer for the writer it is holding and appends to that, so ending a batch only costs
  the shapes already drawn.

- **A double-headed train can change which engine is the lead.** The automatic unit on the trailing
  engine refused to take the train - "a box that could promote itself would be a second driver" - and
  yet the button was lit on exactly the units that could never act on it, so the only visible way to
  promote an engine was the one way that did not work. Nothing here decides anything: the press is a
  player standing at the unit, and the key on that same console has always been allowed to take the
  train. The refusal is gone and the unit now asks the console's own checked path, as its own
  documentation always claimed it did - including the key, so a console registered to somebody answers
  only to that player here as well. Taking the train over also stops demanding a centred reverser: a
  helper's reverser is a mirror of the lead's, sign and all, so centring it meant walking back to the
  engine that already had the train. Power off and standing are still required, and the refusals now
  say so instead of talking about changing ends. The key itself goes through the same path, so turning
  it is no longer the one way of taking a train that asked no questions at all. A new `lead` probe
  prints the consist as it was resolved - which desk carries the claim, which end has the authority,
  which car each desk stands on, the coupling graph itself, and per engine the load, the stress and
  the capacity the load is a percentage of, because the window's one percentage per engine cannot say
  whether two engines differ in force or in what their sources can give.

- **A train coupled with copycat couplers is coupled in the window too.** SimuRail ships a
  disguised automatic coupler whose block entity is a *sibling* of the plain one - same interface,
  same fields, different superclass - and the coupling graph read the partner field off the plain
  class. Handed the disguised coupler, that field answered "object is not an instance of the
  declaring class", the exception was swallowed one coupler at a time, and the train looked
  uncoupled while the cars were physically joined. The interface is now what recognises a coupler and
  the field is looked up on the instance's own class; releasing a joint from the window went through
  the same wrong class and is fixed with it.

- **A point machine finds the points it is standing next to.** It looked four blocks out from its own
  corner, at the same height plus two, and only accepted a block entity whose class name matched
  SimuRail's exactly. A box placed beside the sleepers - the normal way to place one - is five or six
  blocks from the switch block and often a block or two above it, so the machine reported "no switch"
  while the player was looking straight at one. The reach is now eight blocks, height is searched
  separately from distance so standing on a platform above the points does not read as being far
  away, the switch class is matched by assignability rather than by name, and the first look happens
  on the tick after the block is placed instead of up to a second later. The bridge also loses one
  method lookup failing as a reason to stop reading and writing altogether: each SimuRail method is
  now bound on its own, so a renamed helper no longer turns every machine's indication into "unknown".

- **The marker on the desk's map points the way the train is going, and is no longer buried under the
  track.** Two separate faults, both visible at once. The plate's own y axis grows towards the far end
  of the desk, which is where the train is heading, but the picture was projected onto it with the
  wrong sign - so the whole drawing came out turned half a circle, the track the train had just run
  along went off the far edge, and the arrow seemed to point at the driver. And the arrow sat at a
  depth nearer the plate than the track it crosses, so passing trains drew over the one thing on the
  plate that must never be covered; the layers now step outwards in a fixed order - track, car band,
  station, marker - instead of three of them sharing a depth.

- **The window's direction arrow is visible when the map is zoomed out.** It was there and six pixels
  wide, smaller than the white car band it sits on. Ten pixels at the floor, and a wider dark outline
  underneath, so it survives crossing its own footprint.

- **The scale caption moved to the bottom right corner.** It sat on the position row, which put a lone
  figure a long way from the right edge with the rest of the foot empty to its left.

- **The desk's map no longer blinks off, and no longer flickers between two positions.** Two causes,
  both of them the same mistake - treating a failed lookup as an answer. A unit decided whether it
  was wired up every ten ticks by asking the car's block map for its console, and Sable rebuilds that
  map on paste and at chunk edges; for a few ticks the lookup came back empty, the unit announced
  itself unplugged, and the renderer stopped drawing the whole plate. It now keeps its verdict for up
  to two seconds of failed lookups. Separately, an update tag that arrived without the picture bytes
  blanked the copy on the client; a tag with no picture now leaves the old one on the desk.

- **The picture no longer hides because the unit is not in charge.** Whether the unit may command
  the train is a fact for the readout and the lamp. The map, the cars and the marker are facts about
  the railway underneath, and they are drawn whatever the answer is - an unplugged unit on a
  locomotive still stands on track worth seeing.

- **The ATC window shows the railway again - it never did.** Since the display went full-screen it
  opened on a flat field with the chrome around it: no track, no stations, not even the arrow for the
  train. The picture was never missing from the server; it was drawn from `renderBg`, and in 1.21 a
  container screen reaches `renderBg` only through `renderBackground` - which this screen overrides
  to paint one flat colour instead of a blur. Returning from that override without calling
  `renderBg` deleted the only call site, so everything hung off a dead path. `renderBackground` now
  fills and then calls it, which keeps the intent (no blur nobody would see) and puts the map back.

- **A railway no longer leaves the panel.** Pieces were culled only when both of their ends were
  outside the rectangle, which left every piece that straddled the edge running out over the desk and
  up the brass lip. A block entity renderer has no scissor of its own, so each piece is now shortened
  to the rectangle before it is drawn - Liang-Barsky, four trims, no allocation - and station squares
  are clamped the same way.

- **The map's blue border is gone.** It was drawn to tell an empty plate from a picture in the wrong
  place, and it was the same family of colour as the track inside it: from any angle the two read as
  one drawing and the reader could not tell track from frame. The brass surround is the frame.

## 1.21.0

The console is rebuilt around what a driver actually does with it. It had one seven-position handle,
which is a control panel's idea of driving: pick a speed off a list and the train does the rest.
What a driver has under his hands is three separate things - how hard to pull, which way, and how
hard to stop - plus a row of switches, a key, and one button that un-does a mistake. That is what
the block is now, and the settings that used to be implicit in the handle are on a panel.

### Fixed

- **The unit's train-number strip hung in the air above the cabinet.** The font grows upwards from
  its baseline, and the strip was drawn with its baseline one pixel below the top of the glass, so a
  whole row of glyphs sat above the bezel where the model has nothing behind it. The baseline is now
  a full ascender down. The cutting was also testing only where a glyph started, which let the last
  one hang half over the edge; a glyph is drawn only when it falls entirely inside the glass. The
  strip is drawn with a polygon offset instead of see-through depth, so it can no longer be read
  from behind the cabinet. The glass itself was 6.1 model units tall, which left the strip
  squeezed against the bezel; it is 6.75 now, with the steel rule moved up to match.
- **The far end of a double-ended locomotive reported itself as a helper.** "Helper" is a property
  of the *machine*: two engines under one driver, the second repeating what the first says. The
  consist compared desks instead of locomotives, so the desk at the other end of the same engine -
  which stands on the same sub-level as the lead - came out as a separate engine and the panel read
  "helper, under L000017" on the locomotive numbered L000017. The consist now records which car each
  desk stands on, counts locomotives rather than desks, and answers "is this the driving machine"
  separately from "is this its driving desk". A twin-desk engine therefore reads 本务, or 单机 when
  it is alone, and the end row is the only place the two ends differ.
- **Changing ends could leave both ends unable to drive.** The authority moved to the other desk
  but the lead was still resolved as "the desk that claimed", and claims are per desk, so after a
  change of ends the new end was not the lead while the old end no longer held the handles. Claims
  are now resolved per locomotive (a claim on either end is that machine claiming) and the end that
  holds the reverser answers, so the resolution follows the authority. Taking over an engine also
  hands the handles to the end the driver is standing at, rather than to whichever end sorts first.
- **A locked end was refused as if it were another locomotive.** Working the far end of the lead
  engine returned "a helper does not drive directly" instead of "this is not the driving end", and
  the settings page refused it outright even though a locked end is supposed to be able to
  configure. Both checks now ask the machine, and only the drive interlocks ask the end.
- **The speedometer and the speed repeater were dead on every client.** Not slow, not wrong: a
  dash. The reading is measured against the physical bogeys and reached through the gearbox, and
  the gearbox is found by a sweep over the structure that only the server can make, so on a client
  the console had no gearbox to ask and answered "no reading" for ever - while the panel beside it,
  which is fed by the menu's own packet, showed the speed correctly. The console's data now carries
  the measured figure and repeats it five times a second, which is what the needle, the repeater
  and the aim tooltip all read.
- **The needles swept the wrong way.** Zero sat at the right stop and full scale at the left, so
  every reading was mirrored: a locomotive at a standstill looked like it was at maximum, and the
  printed red mark at two o'clock was at the far end from full scale instead of beside it. They now
  start at the lower left and climb clockwise, as a dial is printed. The two needles were also grey,
  because the tint the renderer had been passing was never used - the speedometer's is red and the
  brake gauge's white, which is the only thing that tells the two apart at dial size.
- **The speed repeater read backwards.** A locomotive at 13 km/h showed "Ɛ1": the screen is on the
  north face, where model +X runs to the driver's left, so laying the digits out along +X reversed
  their order and mirrored every stroke. The repeater now lays out from the high-X end and mirrors
  each digit inside its own box, and the load bar fills left to right rather than from the far end
  backwards.
- **A frequency board in a switch well did nothing, and Space would not open it.** Two separate
  faults. AFN addresses a device by the boards in its two frequency slots, but the panel demanded a
  channel name typed into a text field before it would open an endpoint at all - so a board was an
  inert item that also happened to join Create's link network. And the wells were painted icons, not
  slots, so the board's own editor, which AFN opens when Space is pressed over a hovered slot, had
  nothing to find. The wells are slots now (display-only: an address is still stamped as a likeness
  and never taken from the player), the panel implements AFN's board-host interface through
  ``compat.afn.AfnCabMenu``, and the addresses themselves open the endpoint - a board in a well is on
  AFN, a plain item is on Create's network, and both run at once.
- **The switch page no longer has an AFN channel row.** With the boards carrying the address, the
  name that row edited decided nothing; it is gone rather than left as a field that looks like it
  does something. The control id stays retired at 17 so the numbers below it do not shift.
- **The switch page's address hint ran through its own caption.** The hint was drawn right-aligned on
  the same line as "红石频率", and in Chinese both strings are wide enough to meet in the middle, so
  the two were printed on top of each other. The hint is gone: what it said (a held item stamped as
  the address, not consumed) is what the two wells are for, and the block's description says it.

### Changed

- **The scale's axle figure says which bogey it belongs to.** "Axle load 3.0" sat beside "car mass
  12.8, 4 axles", and the two do not multiply out, because the beam split gives the two bogeys
  different shares of the car and 3.0 is the share of the bogey standing on the section divided by
  that bogey's two axles - the other bogey carries 3.4. The row now prints the division it performs
  (bogie share / axles) and the car row prints the bogey count, so the arithmetic closes by eye.
  The definition is the weighing standard's: an axle load is one wheelset's load, and the vehicle
  mass is the sum of them; car mass / car axles is only the average.
- **The scale reports the mean axle load and the worst axle-load spread.** The average the old row
  implied is now its own row (car mass / axle count), and beside it the largest deviation of any
  axle from that average as a percentage - the quantity the weighing standard calls 轴重差, which
  is the one number a yard wants when it is checking whether a loaded car is lopsided. Both are
  computed from the same lever split, so they cannot disagree with the axle figure above them.
- **The caps stand on the flat in front of the driver, not between the levers.** The middle of the
  desk is still behind the levers, so the caps were read over three grips; ahead of them there is
  nothing between the driver and the caps at all.
- **The reverser stands a hand's width from the throttle.** The two handles of a driver's
  controller are worked by one hand, and a hand closing on the throttle was catching the reverser
  beside it.
- **The panel's speed rows read km/h.** The actual and the demanded figure were the last two in
  blocks per second, which made the panel disagree with the repeater above it.
- **A tooltip is one line, and the detail is behind Shift.** Ten blocks, each described in a
  paragraph, in a creative tab: the paragraph was skipped and the sentence that says what the thing
  is went with it. The default line is now that sentence plus a hint; holding Shift shows the full
  text, broken at sentence ends. The JEI pages keep the long version, which is where it belongs.
- **The handles are grouped and the switches have the middle of the desk.** Three levers spread
  evenly across a desk is a row of levers; two together at the left hand and one at the right is a
  driver's controller and a brake valve, which is what a real cab is. The throttle now stands beside
  the reverser, and the six caps occupy the flat between the two groups, where nothing swings over
  them. Before, four of the six sat directly behind a grip and were read through it.
- **The instruments sit higher on the panel.** Their plates and their cluster moved up by 0.95: the
  band of blank panel above them was the one place they could go, and the levers reach exactly the
  height they used to occupy. What is left below is the strip the key and the red button stand in.
- **A cap's page is a name, two addresses and a reach.** The five function chips are gone, and with
  them every word on that page that described a click. The name is a field on the page - letters and
  digits in any script, sixteen code points - so a cap can be called 灯光 without opening anything
  else.
- **The panel says 构造速度, and the speed repeater reads km/h.** The rating is a locomotive's
  rated speed, which is a number on a plate, not the fastest this one has ever gone. The three-digit
  repeater on the panel face was blocks per second; a driver reads km/h.
- **The throttle is a lever, not a slide.** The slide was the wrong control for it: it has no
  handle to rest a hand on, it cannot be found by touch, and its setting is read from a knob lying
  flat - which at arm's length is a knob seen edge-on. The centre of the desk now carries a brass
  power lever in a quadrant, standing between two cheeks, and the family: all three controls on
  this desk are now the same kind of thing, pushed or pulled. The mode switch still decides what
  the position means - stepless it is a fraction of the rating, nine detents it snaps to the
  nearest notch - but the gesture is the same in both.
- **The brake handle reads its own position.** A click ahead of the grip applies, one behind it
  releases, and the middle of the travel is the middle of the range: push and pull, no modifier.
  Sneak is kept as the shortcut to a full release, because releasing in one movement is the one
  thing a click somewhere else cannot express, but nothing requires it any more. The angle is
  measured from the pivot rather than taken from the height of the hit, because a grip is a box
  and its top and its side are a unit apart - a height reading gave two different brake settings
  for one handle position depending on which face the ray caught.
- **Aiming at a control names it.** One line follows the crosshair: what the thing is and what it
  is set to - "reverser · forward", "throttle · 62 %". Not an instruction. The console has
  seventeen working parts on one square metre, and the only thing telling the switch at x=2.8 from
  the one at x=4.1 is a colour; a player who has to open a menu to find the horn does not use the
  horn. What a click does was the second line for a while, and it earned its removal: it said the
  same six words over and over, it hung in the sight line for as long as the crosshair rested, and
  on the reverser it listed the three positions the first line already carries. The desk, the panel
  and the hood say nothing, on purpose - a tooltip that appears everywhere stops being information.
- **Nothing clicks while the panel is being used.** The lever click belongs to a handle being
  moved, and it plays from the block. A click on a button in the settings panel is not that: the
  player is typing into a menu, and a lever clacking off to his left has no cause he can see. The
  block's own controls still click.
- **The hood has an underside.** The visor reaches back past the panel and overhangs nothing for
  the last nine tenths of a unit, so from behind, at eye level, its underside is in plain sight.
  It had five faces and no sixth, which meant the inside of the hood was not drawn at all: the sky
  came through the gap and the block looked like it had lost a face. The same was true, one unit
  wide, under the screen and under the brass lip.
- **The large surfaces are 64 pixels, not 16.** A face fifteen units across samples a window of
  its own size out of UV space, so on a 16-pixel image one texel is one model unit and a texture
  can only be a flat colour - anything drawn on it is a patch a full unit wide, which is how this
  block first came out as a black slab with grey blemishes. At 64 the same face gets a quarter
  unit per texel, and the cabinet, the desk and the panel carry brushed metal instead of paint.

- **The settings panel opens from the black base and nowhere else.** A driver leans over this
  block for minutes at a time, so a click that lands on the desk or on the instrument panel while
  he reaches for a lever must not open a menu: it now answers with a hint instead, and the panel
  lives behind the cabinet below the desk - the one part of the block nobody touches while driving.
- **The cabinet and the panel are steel and charcoal, not black with grey patches on them.** The
  panel carried a ring of four bright screws and the cabinet four rivets; both textures are sampled
  by faces fourteen units across, so one texel is one model unit and a rivet four pixels wide came
  out a full unit across and four times over. In daylight the console read as a black slab with
  blemishes. Both textures are grain only now, the body is mid grey rather than near black, and the
  structure those marks were standing in for is modelled instead: a steel frame around the
  instruments, a ledge under the key and the button, louvres and a door seam on the back.
- **The dials are drawn at 64 pixels, not 16.** The dial's face samples a 5.4 x 4.95 window of UV
  space, which on a 16-pixel image is under six texels across - not enough for a ring and a scale,
  and the first attempt proved it by coming out as one cream blob. The window is a fraction of the
  UV space rather than of the image, so a 64-pixel gauge puts 21.6 texels across the same face and
  the scale reads.
- **The switch caps show their own colour.** The button atlas packed six colours into 2x2 blocks,
  which is smaller than the sampling window the UV check allows, so every cap bled into the next
  colour and came out amber. The blocks are 4x4 in a 3 by 2 grid.

- **The block is the train operating console, 列车操纵台.** It was "司机台" / "Driver's Cab", which
  names the room rather than the console: a cab is where the driver stands, the console is what he
  puts his hands on. Block name, goggles header, command output and all the prose follow. The
  translation keys and the class names still say `driver_cab` - internal names, nothing a player
  sees.
- **The throttle is a slider with two scales, not a seven-notch handle.** Real stock is built one
  way or the other: a 韶山 controller has numbered notches and a spring-loaded handle, a modern desk
  has a stepless reference that the computer turns into torque. Both are the same physical handle,
  so the mode is a setting - nine notches, or continuous - switched by clicking the word beside the
  section heading. The handle stores a power demand from 0 to 1, never a speed: storing the speed
  would silently re-scale the handle every time the rating was touched, or the train got longer.
- **The rating is on the panel, on a brass slider.** Full scale is the maximum speed, 5 to 120 m/s,
  default 60. It is a scale on the dial, so it gets a slider; the handle is worked on the block, so
  it does not.
- **The reverser is its own handle, and it belongs to its own end.** Two consoles on one locomotive
  are one console, but "forward" at one end is "backward" at the other, so the reverser is the one
  control that is not copied through the consist. It only moves with the throttle at zero and the
  train standing, which is the interlock a real reverser has and the reason the red button exists.
- **The brake is its own handle, and it brakes the whole train.** A physical bogey takes its brake
  from the redstone level of the block above it, squared - so a console, which cannot supply a
  signal to a position, would have to fake one. It uses SimuRail's remote channel instead, the same
  one a hand-held controller uses: the desk writes a demand for every bogey in the consist on every
  tick, the bogey takes the strongest of all the sources asking, and nothing else's brake is
  disturbed. The bogey squares what it is given, so the handle is square-rooted on the way out -
  half travel asks for a quarter of full braking, which is what a brake valve does and what the hand
  expects. Traction is withheld for as long as the handle is off its stop, and the panel says so on
  the state line rather than leaving the driver to guess which one wins.
- **Six switches, and every one of them does something.** A row of caps that only clicks is a prop,
  and a prop on a control desk is worse than an empty panel: the driver reaches for it once, nothing
  happens, and from then on he stops trusting the rest. Each cap is assignable to headlight, tail
  light, panel light or horn; clicking a cap throws it, the panel decides what it is wired to, and a
  cap left unwired refuses with a reason instead of swallowing the click. Sanding and the blower are
  absent on purpose: they would have to change SimuRail's wheel-rail model to mean anything.
- **The red button returns traction to zero and centres the reverser.** It is not labelled as an
  emergency brake, because it is not one - the brake is the brake handle, and a button that claimed
  to stop the train while only lifting off the power would be a lie told in the one place a driver
  looks when something is going wrong.
- **The key decides who may drive, and it is off by default.** Authorisation is a server matter, so
  the default is the single-player answer: everyone at the desk may work it. Turn it on and the
  console binds the player who turned it on, and only he may touch the handles; changing ends still
  goes through the panel, so an engine can be handed over without walking round it.
- **Settings on one panel, controls on the machine.** Clicking the desk opens the panel - throttle
  mode, maximum speed, what each cap is wired to, authorisation. The throttle slot, the two levers,
  the caps, the key and the red button are all on the block and are worked by clicking them, the way
  Dashpanels does it. What differs from Dashpanels is that this console is one machine rather than
  six independent widgets, so it gets one screen instead of a screen per cap.
- **The handles move.** Each one is eased toward the position it has been commanded to, so a lever
  swung by a click travels instead of teleporting, and a handle the interlock refuses stays where it
  is rather than twitching.

### Fixed

- **The console's outline and collision volume turn with it.** The shape was stated once, facing
  north, and returned unchanged for all four facings while the blockstate rotated the model: on
  three of them the selection outline floated beside the desk and the player walked into air. The
  boxes are still stated once, in model units, and are now turned by the same quarter turn the
  renderer applies - `(x, z) -> (16 - z, x)` - so the outline hugs the model on every facing. The
  hood over the dials and the front lip of the desk were also missing from it, which left the tallest
  part of the block with no volume at all.
- **The switch labels were drawn outside the panel.** All six were placed with
  `leftPos`/`topPos` already included, inside a label pass whose pose is already translated to the
  panel origin, so each one landed at twice the offset: the caps looked empty, their captions sat on
  the inventory behind the screen, and clicking a caption did nothing because the buttons were
  somewhere else. The panel now keeps one set of relative coordinates and converts them once
  (`ax`/`ay`), in both the drawing and the hit tests.
- **The panel is wide enough for its own words.** 176 pixels is a width measured for English; a CJK
  glyph is nine wide against six, so the readouts, the six cap captions and the two actions on a row
  were touching. The panel is 208 by 240 now, with a table of baselines, a rule between sections,
  captions for both speed readings, and the cap captions inside their own cells. The two tall rows
  that used to fall off the bottom edge are no longer at it.
- **The handles, the caps, the key and the red button are solid.** They were left out of the block's
  collision volume, so the ray passed straight through them and landed on the desk behind: how far
  behind depended on the angle, and for a lever grip standing two units above the desk it was five
  units - past every click box, which meant clicking a lever opened the settings panel instead of
  moving it. A fixed amount of "reach back" past each control had been papering over this, which is
  right for flat caps and wrong for anything taller. The controls are now part of the shape
  (`CabPanel.VOLUMES` is read by both the shape and the click test), the ray stops on the surface
  aimed at, and the outline of the block is the outline of the model.

### Added

- **Instruments: a speedometer, a digital repeater, a load bar and three telltales.** The console had
  painted dials that always read the same thing, which is a picture of an instrument rather than an
  instrument. The dial faces are now printed scales only, and the needles are drawn each frame from
  the block entity: speed against the 120 m/s full scale, brake against the handle. Between them,
  three seven-segment digits repeat the speed for reading at a glance, a ten-segment bar shows the
  throttle demand, and the telltales show lead engine, brake applied and traction asked for.
- **The desk is painted steel, not a void.** At (32, 35, 39) it was darker than the cabinet under it,
  so the console read as one black mass with brass edges and the black grips disappeared into it.
  The desk is now a light grey three values clear of the cabinet and one clear of the panel: light
  enamel inside, one dark panel for the instruments, black for anything the hand grips - which is how
  a real cab is finished, and also what makes the piece legible.
- **The console, its caps and the train take names.** A number is how the mod tells two locomotives
  apart; it is not how a driver tells them apart. The cab and the train now carry a name of their
  own - letters, digits, spaces and the three marks `-`, `_` and `·`, sixteen characters at most,
  Chinese included - edited by clicking the field on the settings panel, and each of the six caps
  can be named the same way. The name is what shows. The allocated number is still there and still
  the identity the consist and the save file use, and it is what the field falls back to until
  somebody types over it, which is why an un-named console has one field and not two.
- **A named cap drops its slot number and says on or off.** `Switch 3` becomes `Headlight`: once
  the cap is called something, the number is a fact about the block rather than about the lamp, and
  it only comes back when the name is cleared. The state is written out beside it - `Headlight · On`
  - rather than left to the coloured pip the row used to carry, because a pip has to be learned and
  `on` does not; the two words come from the same keys the aim tooltip uses, so the panel and the
  crosshair cannot disagree about a cap. What the cap is wired to is no longer repeated in the
  cell: it is a setting, it changes while the player is in this panel, and the number, the function
  and the state written together overflow a ninety-pixel cell in Chinese and by half in English.
  The function is one hover away, on the cell and on the cap itself. All six start unnamed.
- **A cap can be wired to a redstone frequency, and to an AFN channel.** Clicking a cap now opens a
  page for it rather than walking its function in place: five function keys to pick from, the two
  frequency slots under them, and a channel name below those. The two slots are Create's own
  addressing - put the same pair of items in a Redstone Link and this cap drives it, 15 while it is
  thrown and 0 while it is not - and with AFN installed the same pair also carries a named channel,
  so a cap can be addressed by board and channel instead of by two items. The pairs are stored on
  the console and put on Create's network by a transmitter of this mod's own, because a Create
  `LinkBehaviour` serialises into two flat keys - six of them on one block read back the last one's
  pair on load - and draws a value box wherever it is told to, which here would be six boxes over
  the instruments. A cap with a frequency but no function still throws, and still transmits.
- **Reach can be set per cap: `By distance` or `Any distance`.** Create filters a link by the
  server's `linkRange` in a static method that compares the two ends' positions, and offers no
  per-link hook to widen it - so the cap keeps doing the ordinary network update, and on `Any
  distance` it also writes the same strength to every listener on the network itself. Nearer links
  behave exactly as before, because the value pushed is still the highest transmitted strength on
  the network rather than this cap's own, so a second transmitter is never overridden by one that
  merely happens to be farther away. The far push is repeated once a second while the cap is thrown,
  which is what catches a receiver placed out of range after the cap was already on; turning the
  option off clears what was forced, and so does taking the console down.
- **The gearbox owns the direction, and the reverser no longer waits for a stand.** A cab now hands
  over two numbers - how hard to pull, and which way - and the gearbox keeps the direction of its own
  output shaft. A request for the other way is remembered rather than refused: the drive is brought
  to zero, the train is allowed to run down, and the sign is changed once the shaft and the wheels
  have both stopped, which is the sequence the cab used to make the driver carry out by hand. The
  console's own reverser still has to be worked with the throttle closed, because a handle that cuts
  the load without being asked to is a worse surprise than one that refuses; what is gone is the
  requirement to be at a complete stand before the handle will move at all. The direction is saved
  with the gearbox, so a consist has one direction rather than one per desk, and the gearbox's own
  panel slider now goes through the same door, so the two cannot disagree about which way is
  forward. In the probe line the direction appears as `dir=-1`, with `pending=+1` while a reversal
  is waiting.

### Removed

- **A switch has no function any more.** It carried one of four: headlight, tail light, instrument
  light, horn. All four are gone, and with them the lamps on the block and the blaring. The reason
  is that the caps now transmit: a switch has an address and a name, and what answers on that
  address is the player's business, not the console's. A cap that also insisted on lighting
  something on its own block would be two switches in one, and the second one only worked for the
  four things this mod happened to draw.
- **The two frequency wells are not slots.** A slot holds an item: whatever goes in comes out of
  the player's inventory and comes back when it is taken out again. An address is not held, it is
  copied - the player holds a brass ingot up to the console and says "this is the frequency", and
  the ingot stays in his hand. Stamping with an empty hand clears the address, and clearing gives
  nothing back, because nothing was taken.
- **The console no longer has a goggle readout.** Every value it printed - rating, brake, reverser,
  the caps' wiring, the key, the state line - is on the console's own panel, one click away on the
  block the player is already looking at, and the goggles could not show the part that matters: the
  controls. Sixteen translation keys went with it.

## 1.20.5

### Changed

- **The redstone strip stops two sixteenths short of each end plate.** 1.20.4 stopped it at 1 and 15
  so that it did not run over the rims, but its last lit pixel still landed on the rim's own edge
  and the band read as welded to the plates. It is now drawn from 2 to 14 sixteenths, which leaves a
  dark gap at either end and keeps the lit part clearly between the plates rather than against them.

## 1.20.4

Both ends of the gearbox were being judged by a question narrower than the one the physics asks.
The ends now walk the drive line with Create's own pair test, and the strip stops where the housing
stops.

### Fixed

- **The output stops reading "no bogeys" on a drive line with a chain drive in it.** 1.20.3 walked
  the line with an axis test - two blocks are joined when each reports a shaft towards the other.
  That covers shafts, cogwheels and Create's gearboxes, but not a chain drive: it is a two-block
  unit whose halves sit one above the other and are joined by the chain itself, so neither half
  reports a shaft up or down and the walk died at the first one. `gearbox -> chain drive -> [chain]
  -> chain drive -> bogey` is the ordinary way to drop a shaft by one block; on that build the
  panel reported a missing bogey while the wheels were being driven. The walk now asks
  `RotationPropagator.isConnected`, which is the same function Create runs when it decides which
  blocks share a speed, from both ends; chain drives, cog trains, large-gear ratios and any mod's
  `isCustomConnection` are followed exactly as rotation follows them.
- **The input end is walked, not glanced at.** It used to ask the single block against the input
  face whether it was a generator, had a network, or was turning. A source is normally further
  along, and the two answers that could have looked further both fail for a source that is wired but
  not started: Create assigns a network only around rotation that already exists, and a stopped
  source reports neither a source list nor a speed. A portable engine with no fuel therefore read as
  "no source" on a machine that was fully connected. The input is now walked block by block with the
  same pair test and records the first generator it meets - turning or not - so "connected" means
  wired, and the RPM line beside it says whether it is running.
- **A bogey beside the output no longer reads as a missing one.** New verdict
  `the bogey beside this end is not on its axle`, for the case the two old answers could not
  separate: a bogey pressed against the block whose axle points elsewhere. The fix for that is a
  right-angle transmission, not a longer drive line.

### Changed

- **The redstone strip stops at the housing's end plates.** It used to be drawn 0..16 along the
  axis, so it ran over both one-unit rims and read as a band that turned the corner onto the plates.
  It now spans 1..15, exactly the exposed housing between them.

### Added

- **`gearbox probe` prints `in-src=`**, the source the input walk found, or `none`. `src=no` alone
  could not say whether there was no source at all or one that was merely not running.

## 1.20.3

The gearbox is a partition of one kinetic network into two, and the two halves have to hold one
kind of thing each. That rule is now the rule the block is built on.

### Changed

- **A bogey bolted to the housing no longer counts as a drive.** 1.20.1 answered "connected" for any
  physical bogey touching the block, on the argument that a locomotive's final drive is a
  right-angle transmission. The argument was about locomotives and wrong about this machine: it let
  a gearbox drive a bogey it was merely resting on, so the panel said "connected" for a mounting
  with no drive line. The output now has to reach the bogey's axle through shafts that meet face to
  face, which is Create's own test and the same test the bogey applies at its own end. Ordinary
  shafts, cogs and gearboxes carry the rotation there; air does not, and neither does the bogey's
  casing.
- **Nothing connects through a side of the block.** All four sides answer no to a shaft, so the
  block has exactly one connection at each end of one axis. It splits a network; it is not a shaft
  with a texture on it.

### Added

- **The output's drive path must be passive, and that is now checked.** A power source on the
  output side means Create has already put that source and the bogeys on one network, and a source
  turns its network at its own speed: the wheels answer to the motor and the governor controls
  nothing. The walk stops at a source and the whole output is stood down - no speed is generated and
  the panel says why - rather than reporting a connection that is really a bypass.
- **A bogey on the input's network is a fault as well.** The input half is meant to be the source's
  own line. A bogey on it means the source already reaches a wheel set without passing through the
  block, which is the same bypass seen from the other end.
- **The goggles name those two faults** - `a bogey is on the source's network` at the input,
  `a source is on the drive line` at the output - instead of falling back to "connected" or "no
  bogeys".
- **`gearbox probe` prints `in-path=` and `path=`**, each `ok`, `none`, or the offending block's
  coordinates. `bogeys=0` alone could not say whether the drive line was simply missing or had a
  motor spliced into it; these two fields can.

## 1.20.2

A gearbox that was finally fitted correctly crashed the server on its first tick.

### Fixed

- **No more crash when a gearbox starts turning.** `notifyStressCapacityChange` in
  `GeneratingKineticBlockEntity` is one line, `getOrCreateNetwork().updateCapacityFor(...)`, with no
  null check, and `TorquePropagator.getOrCreateNetworkFor` deliberately returns null for a block
  entity that has no network id yet. The first tick that produced an output reported its upstream
  capacity before `updateGeneratedRotation` had attached the block, so the call threw a
  `NullPointerException` inside a block entity tick - which repeats on every reload and locks the
  world. The method is now overridden with a null check, and the capacity is reported after the
  speed has been published, so the network exists by the time the number is handed over.
- **A gearbox whose governor settles below half a RPM now attaches to its network.** Attaching only
  happened inside the 0.4 RPM dead band that keeps the per-tick governor off the packet path, so a
  gearbox holding a fraction of a revolution never joined a network at all: it looked healthy and
  drove nothing. Attaching is a one-off, so it is now allowed past the dead band.

## 1.20.1

Two verdicts on the gearbox panel were wrong in opposite directions, and both came from asking
Create's questions in the wrong order.

### Fixed

- **The output now drives a bogey bolted to it, at any angle.** `RotationPropagator` decides a pair
  is connected only when both blocks report a shaft towards the other, and SimuRail's
  `PhysicsBogeyBlock.hasShaftTowards` accepts only the ends of its own axle. A gearbox mounted on
  the bogey's housing - its side, its top - therefore had no edge in Create's graph at all, even
  though the two blocks were plainly touching, and the panel correctly reported nothing because
  there was nothing: the block was inert. `propagateRotationTo` is asked before that axis test and a
  non-zero answer is taken as the connection, which is the same hook the rocketry mods use for
  their links, and it is how a final drive works on a real locomotive. Adjacent bogeys only, and
  never across the input face.
- **The input no longer reports a source that is not aimed at it.** All three of the old tests asked
  "is a source at that position", and a Creative Motor answers all three yes whichever way it
  points: it is a generating block entity, its generated speed is the dial, and its network has it
  as a source. A motor bolted beside the input block, shaft running past the face, read as
  connected. `hasShaftTowards` is the only one of Create's questions that knows about direction and
  is now asked first.

### Changed

- **`gearbox probe` prints `adj=`**, the faces that have a physical bogey bolted to the block, and
  `shaft=bogey` when the output face holds one. `adj=` is what separates "no bogey" from "a bogey
  on the wrong face" without another round of screenshots.

## 1.20.0

A controlled retarder section had one setting and no way to change it.

### Added

- **The controlled retarder track's critical speed is set on a slider in its editor.** The panel
  used to carry only the two frequency addresses. The section then braked at whatever step the block
  entity happened to be saved with, and nothing in the game could change it -- the goggles reported
  the step, so it read as adjustable and was not. The row sits below the addresses on the same brass
  slider the instruments use for full scale, is notched at the four steps, and reads the critical
  speed out in m/s. It writes the whole section rather than the block: a section shares one enable,
  so it shares one setting, and a run that braked at four different speeds depending on which
  sleeper a wagon was over is a run nobody can reason about.
- **`pot probe` finds a controlled section as well**, and prints whether the section has its
  signal, whether the caps are pressed, and how many blocks the section is, next to the same speed
  and contact lines every other retarder prints.

### Changed

- **A block laid against a run takes the run's critical speed** instead of keeping its own default.
  Building a long section one block at a time now ends with one setting rather than fifty, and
  placing a block can no longer reset a setting made from the editor.

## 1.19.3

A gearbox fitted backwards still ran the train. It should not, and now it does not.

### Fixed

- **Only the output face carries a kinetic shaft.** Create asks both blocks of a pair whether they
  have a shaft towards the other (`RotationPropagator.getRotationSpeedModifier`, the
  `connectedByAxis` flag), and this block answered yes at both ends. That made it look like an
  ordinary shaft from either side: with the drive reversed, the source reached it through the face
  meant to be the output, the block joined the source's network and took its speed, and the bogeys
  were turned by the source rather than by the governor. Reported as "swapping input and output
  still works". The input face now answers no, so the source's network ends there, in either
  orientation.
- **The input is still read with nothing attached to it.** The input face carries no shaft now, so
  nothing is connected to it; the neighbouring speed is taken from the block itself, and when that
  block is a source that has not attached to a network yet, from `getGeneratedSpeed()`. Without that
  fallback a freshly placed source would read as absent for a tick, and a drive line built before
  the engine was wired up would look dead on the panel.

## 1.19.2

The probe could not see a machine that was standing on a car, which is where every gearbox is.

### Fixed

- **Both probes now look for the machine on the car the caller is standing on.** A sub-level keeps
  its blocks in a plot and only moves the pose, so the caller's world coordinates are nowhere near
  the blocks they are standing among; the old world sweep around that position found nothing, and
  "no train gearbox within 8 blocks" was reported for a gearbox under the player's feet. Sable's
  `getContaining(Entity)` answers which sub-level the caller is in, and the machine is read from
  that sub-level's block list. The world sweep remains as the second chance, for a gearbox that is
  genuinely standing in the world.
- **`gearbox probe` and the new `cab probe` print the car's block map**: its id, how many block
  entities it holds, and how many of them are gearboxes. Every "it cannot see the machine" report
  comes down to that map being empty, partial, or keyed differently from what the caller expects,
  and this is the one number that tells the three apart.

### Changed

- **The redstone strip is dim red, not a lit lamp.** The peak is held at 0.62 with green and blue at
  0.14 and 0.10 of it, so the band reads as an indicator on a machine rather than as an alarm: it
  stays clearly lit without throwing light on the wall beside it, and the five rhythms stay
  distinguishable, which they do not near white.

## 1.19.1

A shaft socketed into the wrong face is not a drive line, and the walk was still counting it as one.

### Fixed

- **The output walk now applies Create's own connection test, edge by edge.** Touching faces are not
  a connection: `RotationPropagator.getRotationSpeedModifier` accepts a pair only when both blocks
  carry a shaft towards each other (`hasShaftTowards` on each side of the shared face). The walk
  checked nothing but adjacency, so a shaft laid against the flank of a bogey - visible, and
  carrying nothing - was reported as a wired output. That was the last remaining way the panel could
  claim "bogeys connected" over an output the gearbox cannot actually turn. A physical bogey is
  narrow about this: `PhysicsBogeyBlock.hasShaftTowards` accepts only faces along its own horizontal
  axis, so a shaft driven into its side is refused, and now reported as refused.
- **The probe prints `shaft=`**, the one fact that separates "no shaft" from "shaft aimed the wrong
  way": `yes` for a shaft facing the gearbox, `no:<face>` for one in the wrong face, `no-rotate` for
  a block that is not kinetic, `air` for nothing at all.

## 1.19.0

The gearbox reported connections it did not have. Reading Sable's and Simulated's sources showed that
two of the three assumptions behind that were wrong, and the third only half right.

### Fixed

- **"Output - bogeys connected" no longer means "this car has bogeys".** The fallback that drove every
  bogey of the gearbox's own sub-level whenever the drive-line walk came up empty has been removed.
  It made two different machines answer the same way: a gearbox with a shaft running to its bogey, and
  a gearbox with air in front of its output face. The verdict and the drive now come from the same
  evidence, so an unwired gearbox drives nothing and says so.
- **The walk no longer skips empty blocks.** It used to look up to three blocks along the axis for
  something to start on. Create's own propagation only ever considers the six face neighbours
  (`RotationPropagator.getPotentialNeighbourLocations` iterates `Iterate.directions`) and requires the
  two shaft directions to meet (`getRotationSpeedModifier`, `connectedByAxis`), so a gap is not a
  connection that was being missed - it is not a connection at all. The skip was manufacturing the
  false positives above.
- **Neighbour lookups go through the level again, and find blocks inside a car.** `blockAt` used the
  sub-level block map first, and that map is rebuilt on a period: for up to ten ticks after a drive
  line was finished the gearbox was still reading the old one. Sable registers a sub-level's chunks
  into the parent `ServerLevel`'s chunk map at their plot coordinates and marks them loaded
  (`ServerLevelPlot.addChunkHolder`), and `ServerChunkCacheMixin` intercepts `getChunkNow`, `hasChunk`,
  `getChunkFutureMainThread` and `isPositionTicking` for them, so `level.getBlockEntity` is exact on a
  plot coordinate. The map is kept as a second chance only.

### Changed

- **Create's network is now consulted as well, where it can be.** Counted bogeys are the union of the
  walk and the members of the output block's kinetic network. That covers a belt between two pulleys
  and a line that turns a corner through an encased gearbox, neither of which a face-to-face walk can
  cross. It cannot be the primary answer and the code says why: `propagateNewSource` skips a neighbour
  when both conveyed speeds are zero, so a drive line standing still has no network at all.
- **Asking Sable which car a block belongs to costs one call, so it is now the first question.**
  `blocksOf` and `subLevelOf` used to compare object identities across every sub-level and every block
  in it. `Sable.HELPER.getContaining(BlockEntity)` answers the same thing directly - it reads the
  entity's level and position, looks the chunk up in the container and returns the plot's sub-level -
  and the cross-structure kinetics reference (aeronautics-utility-objects,
  `SubLevelReferenceHelper.findContainingSubLevelId`) resolves it the same way. The identity comparison
  is kept as the fallback, because it is the one answer that cannot be wrong.
- **Asking Sable which car a block belongs to costs one call, so it is now the first question.**
  `blocksOf` and `subLevelOf` used to compare object identities across every sub-level and every block
  in it. `Sable.HELPER.getContaining(BlockEntity)` answers the same thing directly - it reads the
  entity's level and position, looks the chunk up in the container and returns the plot's sub-level -
  and the cross-structure kinetics reference (aeronautics-utility-objects,
  `SubLevelReferenceHelper.findContainingSubLevelId`) resolves it the same way. The identity comparison
  is kept as the fallback, because it is the one answer that cannot be wrong.
- `gearbox probe` prints `drive=line` or `drive=network` instead of `drive=line|car`, and `out-to=`
  now names the block the output face actually touches rather than one up to three blocks away.


## 1.18.1

Two ends of the same mistake: "on this train" was decided too narrowly for the cab and too loosely
for the gearbox.

### Fixed

- **A cab could only see a gearbox in one of its six neighbours.** A desk and its gearbox are usually
  fitted side by side, but not always: a console with the gearbox behind a partition, or a cab at the
  end of a desk run, had a gearbox that was wired to the source and to the bogeys and still refused
  to acknowledge the desk. The neighbour check is still tried first - it is the precise answer for a
  console - and when it finds nothing, the nearest gearbox in the cab's own sub-level is used. The
  search is scoped to that sub-level, which is one rigid body, so it cannot reach another car.
- **"Output - bogeys connected" could be true with air in front of the output face.** Besides the
  drive-line walk, the bogey count used to consult the gearbox's own kinetic network once it was
  attached. A network can contain a bogey that the output face does not point at - the gearbox is a
  member of the network for other reasons - and the panel then reported a connection that was not
  there. The count now comes from the walk alone. A car whose gearbox is not wired through a shaft is
  still covered by the sub-level fallback, and that one is labelled as such on the panel.
- **The probe prints the bogeys the walk reached.** `walk=` lists their coordinates, so a count that
  disagrees with what the player sees can be checked against where the scan actually went, instead of
  being an unfalsifiable number.


## 1.18.1

Two ends of the same mistake: "on this train" was decided too narrowly for the cab and too loosely
for the gearbox.

### Fixed

- **A cab could only see a gearbox in one of its six neighbours.** A desk and its gearbox are usually
  fitted side by side, but not always: a console with the gearbox behind a partition, or a cab at the
  end of a desk run, had a gearbox that was wired to the source and to the bogeys and still refused
  to acknowledge the desk. The neighbour check is still tried first - it is the precise answer for a
  console - and when it finds nothing, the nearest gearbox in the cab's own sub-level is used. The
  search is scoped to that sub-level, which is one rigid body, so it cannot reach another car.
- **"Output - bogeys connected" could be true with air in front of the output face.** Besides the
  drive-line walk, the bogey count used to consult the gearbox's own kinetic network once it was
  attached. A network can contain a bogey that the output face does not point at - the gearbox is a
  member of the network for other reasons - and the panel then reported a connection that was not
  there. The count now comes from the walk alone. A car whose gearbox is not wired through a shaft is
  still covered by the sub-level fallback, and that one is labelled as such on the panel.
- **The probe prints the bogeys the walk reached.** `walk=` lists their coordinates, so a count that
  disagrees with what the player sees can be checked against where the scan actually went, instead of
  being an unfalsifiable number.


## 1.18.0

The gearbox's panel claimed the input had no source on a machine that was wired and running, and its
settings opened on a bare right-click.

### Fixed

- **The goggles reported "input - no source" on a working input, on the client only.** The verdict
  was computed where it was drawn: the panel asks whether the input face's network has a source, and
  a client only receives the block entities it needs in order to draw them - the source on the far
  side of the input shaft is not one of them, so the query returned nothing and the panel denied a
  source that the server could see. The lamp strip, which is decided on the server, was showing a
  long blink at the same time, which is its "both ends wired" rhythm: the two were disagreeing about
  the same machine. The answer is now computed on the server each tick and mirrored as one flag, the
  same way the cab's link state already was.
- **A source with nothing downstream yet counts as a source.** The check required the input's network
  to already list a generator, and a freshly placed source with no consumer attached has no network
  worth listing yet - a normal state during assembly. The check now falls back to the neighbour's own
  generated speed, and then to its measured rotation, before answering "no source".
- **Turning a gearbox end for end left its old output network attached.** Kinetic states were
  compared by axis, and a turn that swaps the facings keeps the axis, so Create considered the two
  states equivalent and did not rewire. The two ends are not interchangeable on this block: the
  facing decides which end drives. States with different facings are now non-equivalent, so a turn
  detaches and rebuilds as it should.

### Changed

- **The settings open on sneak plus wrench; a plain wrench right-click turns the block.** A bare
  right-click used to open the menu, which meant any attempt to place a block against a full cube -
  or to straighten its facing - landed in a panel instead. Sneak plus wrench is the gesture Create
  already uses for "the less common thing", and it cannot be reached by accident.
- **At an end the wrench swaps input and output; at a side it turns a quarter turn.** Create's rule
  turns a directional block until its axis no longer matches the face that was hit, which on an end
  is already true and so does nothing. Here it is the end that matters: flipping the facing is how a
  gearbox fitted the wrong way round is corrected without breaking it. The side behaviour is Create's
  own, unchanged.
- Sneak-wrench no longer breaks the block; mining it still returns it.


## 1.17.1

The lamp strip crashed the client the first time it lit up.

### Fixed

- **The lamp strip wrote vertices without a normal.** `entityCutoutNoCull` declares position,
  colour, uv, overlay, light *and* normal, and `BufferBuilder` does not default the ones a caller
  omits: at `endLastVertex` it checks the accumulated element flags and throws
  `IllegalStateException: Missing elements in vertex: Normal`, which takes the whole client down as
  a rendering crash rather than a single bad quad. Every vertex is now complete, with the face's own
  normal, so the strip also shades as part of the housing instead of as a flat sprite in front of
  it. The fault only appeared once the lamp had a rhythm to show - before that the renderer returned
  early on a dark strip and never built a vertex at all.


## 1.17.0

A gearbox fitted to a physical car could not see the car's bogeys, and the reason was that two
different faults were being reported as one.

### Fixed

- **A gearbox inside a Sable sub-level now drives that car's physical bogeys.** The drive-line walk
  only follows kinetic blocks, and a car body is full of blocks that are not: the moment the route
  from the output face to the bogey crosses one, the walk ended and the gearbox reported "no
  bogeys" while the bogey was three blocks away on the same car. The walk is still tried first, and
  when it reaches nothing the bogeys of the gearbox's own sub-level are used instead. A sub-level
  is one rigid body and its bogeys share one command, so the car is the correct fallback unit; it
  is scoped to that sub-level, so it can never reach a coupled car or another train. The panel and
  the probe both say which of the two answers is in use.
- **"No bogeys" and "no source" are now separate lines.** The tick returned on a dead input before
  it had counted a single bogey, so a gearbox whose source was missing or whose input shaft stood
  still reported that the output had no bogeys - the one diagnosis that sends a fitter to the wrong
  end of the machine. Both ends are read before anything is decided, and the bogey count survives a
  dead input, because it is a fact about the output rather than about the input.
- **A bogey whose speed cannot be read still counts as a bogey.** The count used to be incremented
  after the speed read, so any unreadable bogey silently vanished from the total and produced the
  same "no bogeys" message from a second direction.
- **The JEI plugin loaded its distribution class from the Forge package.** `net.minecraftforge`
  classes are on the compile classpath for legacy reasons and resolve at build time, then fail at
  runtime with `NoClassDefFoundError`, which killed the plugin's GUI handler registration.

### Changed

- **The goggles panel is two verdicts instead of a description.** One line per end: input - source
  connected or no source; output - bogeys connected or no bogeys. The "aiming at ..." line, the ring
  colours and the trailing explanations are gone: a player reading goggles wants to know whether an
  end is wired, not where its ring is painted. A missing end is red, a connected one is the panel's
  own grey.
- The lamp line now names the rhythm only; what each rhythm means is no longer repeated next to it.
- `/create_railway_engineering gearbox probe` prints whether the gearbox landed inside a sub-level
  or in the world, how many physical bogeys that sub-level holds, and a one-line dump of every
  figure the block is working from.


## 1.16.0

Two connection tests were asking the wrong question, and both of them answered "not connected" for
machines that were wired up correctly.

### Fixed

- **The output no longer reports "no bogeys" when the bogey is one block clear.** The drive-line
  walk started on the block immediately outside the output face and stopped at the first empty one,
  so a gearbox mounted a block above its bogey - a normal way to build - read as pointing at air.
  The walk now steps along the output's own axis past empty blocks, at most three, and never
  sideways, so it still cannot reach a bogey the gearbox is not lined up with.
- **The input no longer calls a bare driveline a power source.** The test used to be "the
  neighbouring shaft has a kinetic network", on the assumption that Create only builds a network
  around a source. It does not - a network exists as soon as blocks are attached, so a driveline
  that is coasting or simply built before the engine is wired in has members and no source, and the
  strip claimed the input was powered. It now asks Create's own question: is
  `KineticNetwork.sources` non-empty. That is also the map `calculateCapacity` sums, so "has a
  source" and "can carry load" now agree by construction.
- The upstream capacity reading uses the same test, and keeps its previous figure instead of
  dropping to zero when the network is mid-rebuild.

### Changed

- **The output now faces where the player is looking when the block is placed**, with sneak
  reversing it. Create's convention points directional blocks away from the player, which is
  harmless for a shaft - its two ends are identical - and wrong here, where one end drives the
  train and the other only reads a source. Looking down at a bogey and placing now points the
  output at it, instead of at the sky.
- The probe report now names the block the output is looking at (`out-to=`) and whether the input
  has a source (`src=`), so a mis-aimed gearbox can be identified without guessing.

## 1.15.0

The two ends of the gearbox are now named everywhere a player can read about them, and the item form
grew the one part Create's clutch keeps out of its block model.

### Added

- **The goggle panel says which end is under the crosshair** - output (yellow ring, to the bogeys),
  input (blue ring, to the source), or side. The block is symmetric from the outside apart from a
  one-pixel ring, so a panel reading "no bogeys on the output" while the player is looking at the
  blue end is a panel about a face they cannot see. The face is taken from the same pick result
  Create's own goggle renderer used, because `IHaveGoggleInformation` has no overload that carries
  a direction and the hit face is discarded on the way in.
- **The block's description names both ring colours**, so the two ends can be identified from the
  item's tooltip before the block is placed.

### Changed

- **The item model is its own model, not the block model.** It is laid along Z, carries a
  continuous 6..10 shaft from z=0 to z=16, and takes Create's `display.fixed` angle. This follows
  `create:block/clutch/item`: a block never needs to draw its own shaft because whatever it is
  bolted to always supplies one, so `gearshift/block` has no shaft element at all - but an item has
  no neighbour, and without a shaft it reads as a painted cube. The block model keeps its two short
  stubs, which is what makes the machine's axis visible in the world.

## 1.14.0

The gearbox gets the one thing it was missing to be readable from outside: a redstone strip that
reports how much of the machine is wired, and how far along a cab's request the train is.

### Added

- **A redstone strip on all four sides**, animated in five rhythms and evaluated on the client, per
  frame, from the world clock - one integer is synced, and only when the stage changes:

  | strip | meaning |
  | --- | --- |
  | off | the output network has no bogeys on it |
  | short blink | bogeys found, but the input is not connected to a source |
  | long blink | both ends connected, but no driver's cab on this structure |
  | pulse | wired end to end and a cab is present - driveable |
  | steady | a cab is asking for a speed the train has not reached yet |

  The stages are supersets of each other, so a fitter can read the installation off the light without
  opening a panel, and the strip walks them in the order the parts are usually fitted.
- **The strip is a renderer, not a block state.** A gearbox lives inside a Sable sub-level, where
  setting a block state on the block entity's own coordinates writes to the parent world at the same
  coordinates - not to the plot the block is in. Server-computed animation would also mean a packet
  every few ticks per gearbox to move two pixels of light.

### Fixed

- **The redstone band ran across the axis instead of along it.** The clutch art is drawn for a block
  whose axis runs through the picture, so its band is a horizontal stripe; with the model built along
  +Y that stripe ended up as a collar perpendicular to the shaft. The four sides now use the same
  quarter-turn Create's own gearshift puts on the same texture, so the band is parallel to the force.
- **The block had no shaft.** It was modelled from the clutch's parent model, which is a housing and
  two end plates and nothing else - the shaft of a clutch belongs to whatever it is bolted to. A
  gearbox is the thing the shaft passes through, so both ends now carry a stub standing a third of a
  unit proud of the end plate, drawn with Create's own axis textures. Two stubs rather than one bar:
  the middle of a bar would be inside a solid housing and never drawn, while still having to satisfy
  the uv window rule.

## 1.13.0

The desk stops being an engine. Create and its addons already build power sources; a cab that
generated its own rotation was a second source bolted to the same shaft, and it is gone.

### Changed

- **The driver's cab is a controller, not a power source.** It has no shaft, generates no stress, and
  joins no kinetic network. The drive line is now what it always should have been: a power source the
  player builds, a shaft into the train gearbox's input, and the gearbox's output to the bogeys. The
  handle only says how fast.
- **A cab without a gearbox commands nothing.** That is the honest consequence of the above and both
  surfaces say it in as many words: the panel's state line reads "no gearbox / no drive" in amber, and
  the goggles say the cab makes no stress. Previously the desk silently drove the bogeys itself when
  no gearbox was fitted, which hid the fact that the two blocks are one console.
- **The handle sets a speed, in m/s, everywhere.** The seven positions are -12 / -4 / 0 / 4 / 10 / 25 /
  60 m/s on the panel, the goggles, the tooltips and the probe report; the RPM figures are gone,
  because there is no shaft on the desk to quote.
- **Train gearbox appearance.** Modelled and textured after Create's clutch, which is what a
  transmission ought to look like: the two shoulder bands beside the red friction band are silver grey
  instead of brown, and the ring visible between each end plate and the block's rim is blue on the
  input end and yellow on the output end. The two ends of a gearbox are no longer told apart by
  remembering which way it was placed.
- **The gearbox model is now drawn along its axis' Y**, with the blockstate rotating it onto the
  block's facing, the way Create builds its shafts and rods. The old model was drawn along Z and
  faked the shaft with two stub boxes.

### Fixed

- **The handle asked for twenty times the speed it showed.** The panel reads blocks per second; the
  gearbox's governor works in blocks per tick. The notch value was passed straight through, so
  selecting 4 m/s asked the gearbox for 80. The conversion now happens once, where the request is
  written, and the cab and the gearbox panel finally agree.
- **The cab's goggles reported "no gearbox" whenever they were drawn on a client**, because the client
  cannot see the neighbouring block. The verdict is now resolved on the server and mirrored, like the
  consist verdict it sits next to.

## 1.12.0

One driver per train, one end per locomotive. Both are real operating rules rather than conveniences,
and both change how a rake can be driven.

### Added

- **Consists.** Cars joined by couplers are one train, and the mod now resolves that from the coupler
  graph rather than from anything about how the blocks look: two identical locomotives built from the
  same blueprint stay two locomotives until a coupler joins them. A consist has exactly one lead at
  every moment, and the answer is recomputed each tick, because coupling and uncoupling happen in the
  world at any time.
- **Lead and helper.** The lead's handle drives the train; every helper in the consist locks its
  handle, follows the lead's notch, and shows which locomotive it is under. "Take lead" on the panel
  moves the job, which is the game's version of a dispatcher designating the leading engine. With
  nothing designated the lowest locomotive number drives, so a consist always has a driver and both
  ends of the argument agree without a tie-break on tick order.
- **Ⅰ end and Ⅱ end.** A double-ended locomotive is one desk with one handle, but only one end is the
  driving end at a time - a real engine carries a single reverser key, and it can only be inserted or
  removed with the handle at zero. The other end now refuses the handle and says why; "Change end"
  hands the key over, and only with the train standing and the handle at zero.
- **Train numbers belong to the consist.** The lead's train number is written through to every engine
  in the train, and only the lead accepts a name tag. A helper that is renamed says so instead of
  silently losing the change on the next tick.

### Note

- **The two rules are nested, not alternatives.** A helper's ends are both locked, because a helper
  has no driver; a lead's second end is locked, because one desk cannot be driven from two places. The
  panel states which of the two locks is in the way, so a driver who clicks a dead handle learns why.

### Fixed

- **Both ends of a double-ended locomotive could move the handle at once.** The two ends shared one
  handle value but not one authority, so whichever end was touched last won. That is not how the
  machine works and it hid the reverser interlock entirely.

## 1.11.0

Every locomotive has a number, both ends are one cab, and the blocks inside a car can finally see
each other.

### Fixed

- **Blocks inside a car could not find their neighbours.** A sub-level's blocks live in a
  `LevelPlot`, so `level.getBlockEntity(localPos)` looks at the parent level at that coordinate -
  normally air. The cab therefore never found its gearbox and the gearbox never found its input
  shaft, which made the whole train-gearbox feature inert on an actual locomotive while looking
  perfectly fine in code. Blocks on a car are now read from the sub-level's own map
  (`SableBogeys.blocksBySubLevel` / `blocksOf`), and interactions fall back to it when the ordinary
  lookup misses, since the position handed to an interaction may be either coordinate space.
- **The goggles showed the handle as neutral on the client.** The notch was withheld from the client
  packet, so the overlay - which is drawn client-side - always read the default. Every value the
  overlay shows now travels in the packet; the server remains the only writer.

### Added

- **Locomotive numbers.** A new locomotive is allocated `L000001`, `L000002`, ... from save-level
  data. Numbers are never reused, even for a scrapped locomotive, because every note and signal
  setting written against the old one would otherwise silently point at the new one.
- **One number per physical structure.** A double-ended locomotive has a desk at each end; the second
  desk to tick inherits the first one's number rather than drawing a new one, so moving between ends
  never changes which locomotive the panel claims to be.
- **Train numbers.** A named name tag on the desk sets the train number (not consumed). Left unset,
  it defaults to the locomotive number with a `T` prefix, so a train always has something a
  dispatcher can address. Written to every desk on the same locomotive at once.
- **Handle linkage.** Moving the handle at one end moves the other end. Both are one cab; a far-end
  handle disagreeing with what the train is doing would be a lie the panel tells.
- The panel grew an identity row (locomotive on the left, train on the right) and the goggles gained
  the same line.

### Note

- A train number belongs to the locomotive, not to a discovered consist. Two locomotives coupled
  together each keep their own number; picking which one represents the train is left for the
  dispatch work, where the coupling itself will have to be known anyway.

## 1.10.1

The gearbox actually drives, and the cab can read the speed it is asking for.

### Fixed

- **The gearbox could never output anything.** It found its bogeys through
  `getOrCreateNetwork().members`, but `TorquePropagator.getOrCreateNetworkFor` returns null while the
  block has no network id (verified against Create 6.0.10: it looks the id up, it does not create
  one), and the network is only created when the block attaches as a source, which needs a non-zero
  generated speed, which is withheld while no bogey has been found. That is a closed loop with no
  exit: the block stood there generating nothing, forever. The drive line is now walked outward from
  the output face instead, which answers from the blocks themselves and has no ordering dependency.
- **The cab panel read one field more than the open packet wrote.** `fromNetwork` consumed a
  `held` boolean that `useWithoutItem` never wrote, so the panel consumed the following byte as part
  of the flag. Both sides now carry the same four values.
- **The governor's default conversion was seven times too high.** SimuRail's
  `axleTargetSpeedFactor` defaults to 0.25 in units of blocks per **second** per RPM (its config
  declares it with the `velocity` unit, annotated `/s`), i.e. 0.0125 blocks per tick per RPM. The
  shipped 0.09 made the feed-forward ask for a seventh of the RPM actually needed, and the integral
  spent the first fifteen seconds of every trip walking up to the answer.

### Added

- **Actual speed on the cab.** The panel and the goggles now show what the gearbox's bogeys are
  measuring, next to the requested figure. The cab's own shaft is stopped while a gearbox drives, so
  it has no speed of its own to report; `NaN` is shown as a dash rather than 0.0 m/s, which would
  claim the train is standing still instead of saying nobody is measuring it. The handle and the
  interlock go out on change, the speed on a four-tick period, with a jump of 0.5 m/s or more
  bypassing the period so a brake application is seen as it happens.

### Note

- **One physical structure, one signal path.** A gearbox reads only the bogeys reachable from its
  own output face, inside its own level. Two locomotives built from identical blocks are still two
  Sable sub-levels, so neither the drive-line walk nor the cab-to-gearbox neighbour lookup can cross
  between them, and the panel's state packet is matched by container id rather than by position.
  A's handle cannot move B.

## 1.10.0

The train gets a real transmission, and the driver gets a speed rather than a shaft.

### Added

- **Train gearbox.** A new block between the power source and the bogeys. The face it points at is
  the **output** (to the bogeys); the back is the **input** (to the source). Both carry a shaft and
  look connected, but only the output side joins a kinetic network -- the input side is *read*, not
  joined. That asymmetry is the whole device: with both sides in one network there is one speed and
  nothing to control.
- **Cruise governor.** The gearbox takes a target speed in m/s and holds it. SimuRail derives an
  axle's target speed from the network speed (`axleTargetSpeedFactor * bogey.getSpeed()`), so network
  speed is a speed command, not a gear -- a fixed ratio only holds a speed on level ground at a fixed
  load. The governor measures the train and moves the shaft until the two agree, so a gradient that
  costs speed is answered by opening up, and a gradient that adds speed by backing off.
- **No calibration required.** The RPM-to-speed constant is a SimuRail config value that differs with
  the wheel radius. Rather than read it once and be wrong on the next train, the factor is learned
  from observations, with a feed-forward term to land near the right RPM immediately and an integral
  term to remove what is left.
- **Stress capacity republished, not stress drawn.** The gearbox declares no stress impact of its
  own, so the source's network never sees the train as a load and keeps turning exactly as it did
  before the gearbox was fitted. What crosses the boundary is **capacity**: the upstream network's
  capacity is republished on the downstream network, which is what the bogeys spend. A weak source
  and a heavy train therefore end in Create's own stress overload -- same smoke, same goggles line --
  rather than in a train that is mysteriously slow.
- **Cab integration.** A cab placed next to a gearbox stops generating and writes its handle
  position as a speed instead: R2 / R1 / N / F1..F4 become -12 / -4 / 0 / 4 / 10 / 25 / 60 m/s. The
  desk keeps its seven notches; it is the drivetrain behind it that changed. A cab with no gearbox
  next to it keeps working exactly as it did in 1.9.0.
- **Stop marker interlock covers the gearbox.** A marker braking a rake now cuts the gearbox's
  traction as well as the cab's, on the same three-tick expiry. Braking a car whose gearbox is still
  pushing is the one thing this interlock exists to prevent.

### Changed

- The gearbox panel is a speed dial spanning both directions, with a centre tick for "hold still".
  It previews during a drag and sends one packet on release: the gearbox rebuilds kinetic state when
  its speed changes, so a packet per frame would have it rebuilding twenty times a second.

### Notes

- Two gearboxes fed from one source each receive the full capacity rather than a share of it. That
  is the price of leaving the source untouched; splitting it would require declaring an impact,
  which is exactly what the source is not supposed to feel.
- The output speed is still bounded by Create's `maxRotationSpeed` (256 by default). A train that
  needs more than that needs the server config raised, and the panel will read as capped rather than
  quietly under-delivering.

## 1.9.0

The mod learns to move a train, not just to stop one.

### Added

- **Driver's cab.** A block that is both the desk and the engine: build it on the car, shaft it to
  the bogeys, and the handle sets how fast and which way the shaft turns. Seven positions --
  R2, R1, N, F1, F2, F3, F4 -- at -96 / -32 / 0 / 32 / 64 / 128 / 256 RPM. Forward notches are
  blue, reverse notches red, neutral grey, and the selected one is brass, so a seven-cell row is
  readable without counting from one end.
- **A traction source, because there is nothing else to drive.** SimuRail's physical bogey exposes
  brake, steer and stress overrides and no traction command at all; Create's `Train.throttle` and
  `targetSpeed` belong to the logic-train system, which a physics rake bypasses. Rotational force is
  the only input a bogey takes, so the cab generates it the way Create's creative motor does --
  meaning a cab with no shaft to a bogey visibly does nothing, rather than appearing to work.
- **Handle positions, not a speed dial.** What a train does with a given shaft speed depends on load,
  gradient and friction, none of which the cab knows. Publishing "40 m/s" would be a promise the
  physics does not keep; publishing "F2" is what a driver's desk says and it stays true. The steps
  double, so the first notch creeps and the fourth is full power; a linear set gives two notches
  that do nothing and two that jump.
- **The desk panel**: one row of handles, the shaft speed on a brass plate, and a state line. Drawn
  in vanilla's container palette, like the frequency editor -- the notches are keys that drop into a
  detent, not a slider, because there is no 100 RPM setting between 64 and 128 to drag to.
- **Interlock between the marker and the cab.** A stop marker that is braking a rake cuts traction in
  that rake's cab every tick it acts, and the cut expires after three ticks without a refresh. One
  end pushing while the other brakes is not a braking profile: at low brake levels the two cancel and
  the train runs past the mark, at high ones the wheels slip or the couplers take the difference.
  The cut is pushed marker-to-cab because a cab inside a Sable sub-level cannot see out of its car --
  it cannot list players, find its bogeys, or scan for the marker.

### Notes

- A cab cannot report the train's speed. Reading it means finding the bogeys, which means reaching
  the world from inside a sub-level, which the block entity has no path to. Speed is still readable
  on the speed section under the rails and from the yard.
- The panel is pushed to the client through its own packet rather than through block entity data:
  a cab on a car has no world position for the client to fetch it from, so the open menu is the only
  handle the client has on it.

## 1.8.0

The mod learns to stop a train on a mark, not just to slow it down.

### Added

- **Stop marker.** A board on the track at the point where the head of a train has to stand. A
  physicalised train that comes within 64 blocks of it is braked along a deceleration profile and
  held on the mark; empty hand releases it, a wrench changes the deceleration step (0.4 / 0.6 / 0.9 /
  1.3 m/s²). Laid like ordinary track; straight runs only, like every other machine here.
- **A deceleration curve, not a trigger.** The marker brakes when the train is above
  `v = sqrt(2 a d)` for the chosen `a` and `d` the distance still to run, and coasts below it. A
  single fixed-distance trigger had to either overshoot at speed or crawl in slowly, because the
  distance a train needs depends on how fast it arrived; the curve is the same thing a driver does
  by eye. This is what makes a bogey that can only be braked -- there is no traction command in
  SimuRail's remote interface -- still stop accurately: it never has to accelerate, only to stop
  braking earlier on the next pass.
- **Distance measured to the head bogey**, projected onto the marker's own track heading. The mark
  means "the leading bogey stands on this block", which is something a player can see and check;
  a body-corner offset would depend on which car happened to be first.
- **Braking goes to the whole rake**, not just the head: SimuRail's override is per bogey, so a
  head-only application would brake a fraction of the train's weight. Bogeys are grouped into a
  rake by gaps in their along-track spacing, so two trains standing on the same line are two
  rakes and only the one approaching the mark is braked.
- **Held, not left to friction.** While the train stands on the mark the marker keeps full brake
  applied, refreshed every tick (the override expires after two). The hold is released by hand, and
  the marker then stays out until the track is empty, so releasing does not immediately re-capture
  the train.
- **Overshoot is reported, not hidden.** A run that passes the mark gets full brake and the panel
  reads how far past it went -- that number is the feedback for choosing the deceleration step.
- **Engineer's Goggles panel**: state, distance to the mark, speed against what the curve allows,
  brake level, deceleration step and how many bogeys make up the train. Brake level and speed
  together are the whole verification that the profile is being followed.
- **A lamp on the board**, lit while the marker is braking or holding, with redstone dust off it,
  so a marker in action is visible from the platform rather than only through goggles.

### Notes

- Nothing here routes or authorises anything: there is no path, no route and no interlocking. This
  is deliberately the first half -- whether a physical train can be brought to a stand on a mark at
  all is the thing a route is worth planning around, and it is settled without one.
- The step is a step rather than a free number because it is the value that has to be tuned against
  the ground, and four named steps are quicker to walk through with a wrench than a text field.

## 1.7.6

The scales are widened to what a physicalised train actually does, and the slider that sets them
becomes logarithmic to match.

### Changed

- **The speed box runs to 300 m/s, not to Simulated's 50.** 50 was picked when the only thing on
  these rails was a Create train, whose ceiling is 40 m/s (`CTrains.poweredTrainTopSpeed`; 28 for an
  unpowered train). A physicalised bogey is driven by force and has no speed clamp, so a box that
  stops at 50 reads 15 from the first metre of any serious run. 300 clears anything those rails are
  likely to see. It costs resolution -- one redstone step is 20 m/s at full scale -- which is why
  the scale belongs to each instrument and the default stays at 10.
- **The mass box now runs to 100,000,000 kpg.** A consist of loaded hoppers is hundreds of thousands
  of kpg, and the old box stopped at 5000. The box is still counted in steps of 100 kpg, so it now
  holds a million of them; the two instruments no longer share one index range, and both are clamped
  to their own ceiling on read and on write.
- **The slider's travel is logarithmic.** On a linear travel across a million steps a single car --
  1000 kpg -- would sit one tenth of one percent from the left end, and every setting below a
  hundred thousand kpg would be crammed into the first few pixels. Every decade of the box now takes
  the same distance: a car sits a sixth of the way along a scale car, 100,000 kpg halfway, the
  ceiling at the right end. The speed slider uses the same travel, which puts its default 10 m/s at
  two fifths instead of at the far left.
- **The graduations follow the same logarithm**, so a mark always stands where its number is: 1-2-5
  per decade while the box is three and a half decades wide or less -- the speed box reads
  1/2/5/10/20/50/100/200 -- and 1 and 5 for the wider mass box, 100k/500k/1M/5M through 100M.
  Decades are drawn as the longer marks. Twenty marks do not fit across a hundred and forty pixels
  as a 1-2-5 sequence, hence the wider spacing on the mass instrument.
- **The mass readout is grouped** -- `100,000,000 kpg` rather than eight digits with nothing to
  break them up. Speed values never exceed three digits and are left alone.
- **The retarder's signal plate now stands on the foot.** It had come to rest at mid-height of the
  body face, where it read as a label on the working part and shared a band with the collar above
  it. The plate now fills the lowest band of the casting, flush with the rust foot and a sixth of
  the casting's height: that band is the one with nothing standing proud of it, and brass on the
  base is how a piece of plant marks its tell-tale. The red dust that comes off it follows the plate
  down, so the particles no longer spring from the middle of the machine.

## 1.7.5

The frequency editor stops imitating its neighbours and starts looking like a machine panel.

### Changed

- **The panel is drawn in vanilla's greys instead of being nine-sliced from
  `textures/gui/container/inventory.png`.** The face of that texture is not a flat grey: between the
  armour column and the crafting grid it carries the black plate the player model is rendered over,
  plus eight slot frames and an arrow. Stretching it to this panel's height stretched all of that
  too, so the editor came up with a black rectangle across the channel labels and a set of half-size
  slots floating on the grey. The frame is now four strips and a face -- one pixel of black, two of
  white on the top and left, two of `#555555` on the bottom and right, `#C6C6C6` between -- measured
  off the container texture and reproduced with fills. That is also, pixel for pixel, the frame
  Create's own `gui/player_inventory.png` uses, so the editor sits in the same family as a Create
  screen rather than merely next to one.
- **The slots are drawn the same way**: `#373737` frame, `#8B8B8B` well, one pixel of white on the
  right and bottom. That is the pixel pattern of a vanilla slot, so a slot here and a slot under the
  player's own items are indistinguishable.
- **The slider is a graduated brass bar in Create's palette.** Vanilla's slider sprites are a
  near-black trough built for the dark options screen, and they say nothing about where the value
  sits except where the handle happens to be. The track is now a brass bar outlined in
  `#2A1408`, graduated every five units of the scale -- 5, 10, 15 m/s; 500, 1000, 1500 kpg -- with a
  longer mark at each half, and the part the value has reached filled in `#CEA05A` against the
  `#8A5A33` trough. The knob is cream `#E9D7BC` with a copper foot and a dark line down its middle,
  so it is a pointer standing on a mark. Hovering whitens it.
- **The full-scale readout sits on a brass plate**, sized to the number, which is how Create reports
  a value on its own machines. The caption stays in vanilla's dark grey beside it.
- The panel grew from 184 to 188 pixels to seat the plate and keep four pixels between the slider's
  foot and the inventory title.

### Fixed

- The caption row, the channel labels and the two address slots no longer sit on top of stretched
  foreign sprites.

## 1.7.4

The rod goes one shade darker.

### Changed

- **The sliding rod and flange drop another step**, from 188 to 176 against the cap's 207 and the
  body's 110 -- the same construction, the palette one stop lower. Still bright enough to read as
  turned steel rather than as the cast iron behind it.

## 1.7.3

The retarder's signal plate moves down again, to the foot.

### Changed

- **The plate now sits at the very bottom of the body casting, immediately above the rust-red
  foot.** At the mid height it read as a label on the working part; down here it belongs to the
  base, the way a tell-tale on a piece of plant does. Still clear of the collar and the outer
  bracket, which stand proud of the same face higher up.

## 1.7.2

The sliding rod gets its own shade of steel.

### Changed

- **The rod and flange are one step darker than the cap, and still lighter than the body.** Both
  used to sample `retarder_cap_steel`, whose sampling window lands on the highlight, so the part
  that travels was as bright as the cap sitting on top of it -- the machine read as one pale block
  with a seam. The rod now samples `retarder_piston`: the same turned-cylinder construction, every
  stop of the palette lowered, and a floor above the cast iron behind it. Measured on the faces as
  they are sampled in the model, that is 188 against the cap's 207 and the body's 110 -- a shade
  under the cap, nowhere near the casing.
- The cap face keeps the brightest texture, so the top of the machine is still the top.

## 1.7.1

The retarder's signal plates move down to the foot of the machine.

### Changed

- **The plate is now on the fixed body casting, low beside the foot, instead of on the sliding
  cap.** Up beside the cap it competed with the cap face itself for the eye and read as a bright
  patch stuck on the moving part; down on the body it reads as the tell-tale a piece of plant
  carries below its working part, and it is clear of both the cap flange and the outer bracket,
  which stand proud of the same face a little higher up. The plate is wider and lower than it was,
  since the face it sits on is that way round.
- The plate no longer travels with the piston, so the dust it gives off stays at one height while a
  wheel presses the cap. `TrackLamps.retarder` dropped its `lowered` flag with it.

## 1.7.0

The frequency editor stops being its own visual language and joins the game's.

### Changed

- **The panel is now vanilla's container texture.** The editor used to fill a flat near-black
  plate and paint its own slot frames as grey rectangles, which read as a black hole with slots
  floating on it next to every other interface in the game. It now nine-slices
  `textures/gui/container/inventory.png` -- the same texture a chest uses -- so it keeps the
  two-pixel highlight, the shadow down the lower and right edges and the inset frame around each
  slot, and it follows a resource pack that re-skins the interface. Text is vanilla's dark grey on
  grey; the two channel names stay red and blue, in the deeper tints that hold up against grey.
- **The player's inventory slots are cut from that texture too**, the 18x18 square at (7,83), so a
  slot here is pixel-for-pixel the slot under the player's own items.
- **The two full-scale buttons are one slider.** Forty-nine presses to cross 1..50, and the value
  was written beside the buttons rather than on anything the player could point at. Dragging now
  puts the whole range under the hand. While the handle moves the readout above it follows locally;
  the packet is sent once, on release -- one value per drag instead of one per pixel, which would
  have had the block entity notify its neighbours and broadcast to the link network hundreds of
  times a second. The slider is rendered with vanilla's own `widget/slider` sprites, highlighted on
  hover, so it matches every other slider in the game.
- The panel grew from 180 to 184 pixels so the slider and the inventory title are not flush against
  each other.

### Removed

- **The frequency items hovering over the track.** The block entity renderer drew the two address
  stacks above the rails, where they looked like debris left on the ballast and could only be read
  from a distance anyway. The address is visible where it is set -- in the editor -- so the track
  now uses Create's own renderer and nothing is drawn over it.

## 1.6.0

The full-scale dial leaves the track and joins the frequency editor.

### Removed

- **The copper dial on the speed track and the track scale.** A third fitting in the four-foot, made
  of a different metal from anything beside it, read as debris dropped on the track rather than as a
  control. The full scale was one of the two things this screen already edits, so it moved there
  with the addresses.

### Added

- **Full-scale buttons in the frequency editor.** Two 20 px buttons either side of the value step
  through the same 1..50 box the dial offered: m/s for the speed track, 100..5000 kpg in steps of
  100 for the track scale. A press is one packet; the server clamps the value again before writing
  it to the block entity, and the value comes back to an open panel through the same block entity
  update the readings use, so the screen cannot show a number the device is not using.
- **A shorter panel on the controlled retarder.** It has no full scale to set, so it gets no row and
  no buttons -- 160 px instead of 180, rather than a gap where a control would have been.

### Changed

- **The instructions under the slots are gone from the panel** and live on the empty slot's tooltip
  instead. Keeping the paragraph and making room for the full-scale row would have pushed the panel
  to 196 px -- taller than vanilla's inventory screen -- for text that describes a single click.
- **The two channel labels no longer collide in English.** They are centred on their slots, which
  were 56 px apart, and "Frequency 1" is about 60 px wide: the Chinese pair fitted, the English pair
  did not. The slots are 72 px apart now, which clears both languages by about 10 px.

## 1.5.1

The frequency editor's own layout.

### Fixed

- **The instructions no longer run through the "Inventory" title.** The hint was a full sentence
  wrapped to the panel width, which came out as three rows at 8 px and put the last of them on top
  of the inventory label. It is one short sentence now, centred under the slots; the detail that
  the held item is kept moved into a tooltip on an empty slot, where it only occupies space when
  the player is actually about to make that decision.
- **The two channel labels are centred on their slots.** They were placed a fixed 14 px left of
  each slot, which is right for neither language: "Frequency 1" and "频率 1" are different widths,
  so one of them sat off centre on every locale.

## 1.5.0

The frequency editor stops charging for addresses, the signal indicator moves onto the machine, and
the controlled retarder finally stands on the ground.

### Fixed

- **Setting a frequency no longer eats the item.** The two slots were real container slots, so a
  click moved whatever was in the player's hand into them -- and vanilla took it out of the hand.
  They are read-only now: a click copies the carried stack into the address and leaves the hand
  untouched. An empty-handed click clears the address, which is the only way left to take one back.
  Shift-click, number keys, drags and double-click gather do nothing on those two slots.
- **The player's inventory is drawn.** The panel has no background texture, and only the two address
  slots were being drawn, so the backpack items floated over a flat surface with no grid under them.
  All 36 slots are drawn with the same one-pixel frame now, and the panel grew by 12 px to give the
  wrapped hint room.

### Changed

- **The signal indicator is on the machine, not between the rails.** The two lamps that replaced the
  old frequency cups stood in the four-foot, where they belonged to none of the three devices and
  had to be raised onto the weighing platform to stay visible. Each device now carries its own plates
  on the face a train meets: the front of each axle-counter head, both end faces of the weighing
  platform, the outer face of each retarder piston.
- **The controlled retarder stands on the ground.** Its base casting stopped a fifth of a block above
  the sleeper bottom, so the machine hung in the air beside the track. The cast foot now runs down to
  the bed and the cylinder starts from the top of that foot, which keeps the cylinder the tall part
  instead of ending up with a base taller than the machine.

### Added

- **Red dust off a lit signal plate.** The plates give off `DustParticleOptions.REDSTONE` while the
  block is `POWERED`, the same cue vanilla's redstone torch gives, so a live device reads from a
  distance without looking straight at it. The dust leaves from the plates themselves, on all four
  straight shapes: the block carries no facing, so `TrackShape` is replayed into the same swap and
  45-degree turn the model went through.

## 1.4.0

JEI support, and the frequency editor finished off. The editor's slots left the block surface in
1.3.0 and moved into a menu; this release makes that menu behave the way a player expects from a
modded GUI: JEI knows where it is and accepts drops into its slots.

### Added

- **JEI information pages** — every item carries a page built from the same
  `<block id>.desc` key its tooltip uses, so the two can never disagree. The three addressable
  blocks (train speedometer, track scale, controlled retarder track) get one extra line describing
  the frequency editor, because that is the step nothing in the world tells a player about.
- **JEI knows the frequency editor's panel** — the ingredient list is laid out around the reported
  panel instead of over it, so the second slot is no longer covered.
- **Drag and drop from JEI into the frequency editor** — either slot accepts an ingredient dragged
  out of JEI. The drop becomes a payload to the server, which writes it through the player's open
  menu, so it lands on the same `LinkBehaviour.setFrequency` a mouse drag uses. Any item works, as
  before: the address is the item itself.
- JEI is declared as an **optional** dependency. The plugin is found by JEI's own annotation scan
  and nothing else in the mod names a JEI type, so a pack without JEI loads exactly as it did; the
  offline build drops `compat/jei` when the jar is absent.

### Fixed

- The item descriptions for the speedometer, the scale and the controlled retarder still described
  two slots modelled between the rails. Those pads are gone; the text now says that an empty-hand
  right-click opens the frequency editor.

## 1.1.0

Two measuring sections and a redstone-controlled retarder track. All three are ordinary track to
lay, drive and connect; the measuring sections read SimuRail's physical bogeys, so they need the
same optional dependency the braking does.

### Added

- **Train Speedometer** — reads how fast a train passes: the speed on the section now, that
  train's peak, and the last passage. Engineer's Goggles show all three, with a dash where nothing
  has been measured yet.
- **Track Scale** — reads axle load, car mass and the mass of the whole train,
  from the same load distribution the retarder uses (the car as a beam on equally stiff bogey
  supports).
- **Controlled Retarder Track** — retarder track whose pots stand outside each rail and work
  only while the section has a redstone signal. No signal, no braking: the caps are drawn sunk and
  no brake override is created; cutting the signal releases one that is already applied in the same
  tick. Critical speed still cycles with Create's wrench.
- **Wireless frequency slots between the rails** — all three new blocks carry Create's two frequency
  slots in the four-foot, between two sleepers, where a player can reach them without standing on the
  track. The slots are **modelled, not just hit-tested**: a red pad for the first frequency, a blue
  one for the second, on a thin plate laid on the sleepers, the same way Create's own redstone link
  shows its two slots. The fitting stands 0.028 of a block proud of the ties, so it reads as an
  inlay rather than a box on the track. An empty slot is therefore visible from above, and the pair
  lies across the track on all four level straight shapes. Both measuring sections are transmitters: the speed section sends the live speed,
  the track scale sends the mass of the car on it, each as a 0–15 strength against a full scale set
  with the same value box a velocity sensor uses. The controlled retarder section is a receiver, and
  a received strength is treated exactly like a redstone signal on its section — one frequency board
  switches a whole run, and wireless and redstone can be mixed on the same run. Because the slots are
  Create's own `LinkBehaviour`, they work with a wireless redstone terminal and with AFN frequency
  boards, which substitute for the same two item stacks.
- **Speed output range copied from Create: Aeronautics** — the speed section's full scale offers
  1–50 m/s and defaults to 10, the exact range Simulated's velocity sensor offers. Set both to the
  same value and the same train reports the same strength at either instrument. The reading itself is
  never clipped: the scale only sets where the output saturates, so the goggles still show what the
  train was actually doing.
- **One enable per run** — blocks that are physically continuous share a single signal, so a lever
  anywhere along the run switches all of it. A fifty block installation needs one lever, not fifty,
  and cutting the run in two gives two independently controlled sections. The goggles panel shows
  the length of the section you are looking at.
- Both are laid like any other track, including the four level straight shapes; curves, slopes and
  switches are laid as plain `create:track`, so a line runs through them uninterrupted.
- **Speed unit, switched with the wrench** — a speed section's readout cycles between `m/s` and
  `km/h` on a wrench right-click, `m/s` by default. Only the display changes: readings are stored in
  metres per second, the unit Create: Aeronautics prints, so switching a section never re-scales a
  measurement and two sections cannot disagree about the same train. The choice is saved with the
  block entity and shown on the goggles panel, unit included in every row.
- Readings are stored in the block entity and survive a save reload: a section reports the last
  train that passed, not dashes, after the world is reopened.
- Both are in Create's `create:tracks` block and item tags, so a run can be extended from an
  existing section by clicking it.

### Changed

- Readings use the same units as Create: Aeronautics, so the panel agrees with the instruments a
  player already reads: speed in metres per second (the same ×20 conversion Simulated's velocity
  sensor applies) and mass in `kpg`, the number Simulated prints for a contraption's mass. Both were
  previously shown as km/h and tonnes, which made the same train read two different ways.
- Items and descriptions now use railway engineering terminology, in both languages. The two 1.0.0
  items become a **Hydraulic Retarder** and a **Retarder Train Track**; the new pair are a
  **Train Speedometer** and a **Track Scale**, and the redstone-gated one is a
  **Controlled Retarder Track**. Only display names changed — registry ids, track
  materials and existing worlds are untouched.
- The gated track no longer talks about being "powered". A retarder is hydraulic: it needs a
  redstone signal to stand its caps up, not a supply of electricity, so the panel now reads
  "braking off (caps withdrawn)" and the description says a signal stands the section ready rather
  than that the section is switched on. Same behaviour, accurate wording.
- Item tooltips are back to one line: the long dark-grey usage hint under each description is gone
  from every item in the mod. It ran to four wrapped lines and pushed the description off the tooltip
  it was supposed to support. The same information stays in the goggles panel and the chat feedback.
- The goggles panel on the measuring sections shows only measurements now. The two setting lines at
  the bottom — full scale and the transmitted wireless strength — are gone: both describe how the
  block is signalled rather than what it read, and the modelled slots show the connections directly.
- **The full-scale dial is copper now.** The plate itself is unchanged — same 3.2-unit footprint in
  the four-foot, same inset cap on top — but it is painted with Create's own copper valve handle
  sheet (`create:block/valve_handle/valve_handle_copper`) instead of the mod's iron. At three
  texels across, an iron plate with painted tick marks collapsed into one grey stripe that
  disappeared into the ballast, and grey was the one colour the fitting could not be: the frame,
  the cups' walls and the ties around it are all grey. Copper separates it from the ballast, sits
  in the same palette as the red and blue cups, and is the metal the mod already uses for anything
  a player turns. The uv window is taken from the sheet's solid copper corner rather than the
  panel's usual one, because the sheet's transparent gap sits at u = 6 and the default window would
  run across it.
- **The dial's readout fits the dial.** The floating number on the full-scale slot was drawn at
  `ValueBoxTransform`'s default font scale (1/64), which is sized for a slot on the face of a whole
  block: Create normalises every readout to nine glyph units wide before applying it, so "10" came
  out 3.4 model units across on a 3.2-unit plate and hung off two edges. The dial slot now reports
  a font scale of 1/96, which draws the same number 2.25 units wide, inside the plate's 2.8-unit
  cap. The two frequency pads keep the default -- an item is drawn in those, not a number.
- **The three fittings now say whether they are live.** Each plate carries two redstone strips, one
  down each outer edge outside the frequency pads, and they switch from dark to lit when the block
  is actually doing something: on a speed or weighing section when it is transmitting a strength,
  on a controlled retarder track when the section has its redstone signal. Nothing about the fitting
  changed shape, so the strips sit where Create's redstone link puts its own band — along the rim of
  the controller — and the two states are the same pair of sheets that link switches between
  (`redstone_bridge.png` / `redstone_bridge_powered.png`): the sheet's red band goes from 86,1,1 to
  205,0,0, about two and a half times the brightness with the same hue and the same seams. The state
  is a blockstate property driven by the block entity, exactly as `RedstoneLinkBlockEntity` cycles
  its own `POWERED`, so it reaches every client without a renderer of our own: `powered` on the two
  measuring sections (new), and the existing one on the gated track, which now also picks between
  four models per shape — strips lit or dark, combined with caps up or sunk.

### Fixed

- **The frequency pads still only answered a straight-down look.** The reported hit point had been
  moved onto the click plane, which made the comparison exact — but only for clicks that reach that
  plane at all. A track's selection shape is a 4/16 plate, so a ray from three or more blocks away
  meets the plate's *side* before its top and lands at a height between 0 and 0.25, where no pad is
  drawn: the y term rejected it and Create's handler did nothing. The pads worked from directly
  above and were dead from where a player actually stands, on all three blocks. `TrackLinkInteraction`
  now takes those clicks: where Create's own test fails, it intersects the view ray with the plane
  the pads lie in — which is inside the block, so the ray always crosses it, and the crossing point
  does not move with the viewing angle — and sets the frequency there. It never runs where Create
  succeeds, so no click writes twice or plays two sounds, and it keeps Create's gates: no sneak, no
  spectator, no wrench and no linked controller in hand.
- **The slots only answered the cursor when looked at from almost straight above.** A track's
  selection shape is `TrackVoxelShapes.orthogonal` — a plate from y 0 to 4/16 — so every click from
  above samples y = 0.25, while the pads and the dial are drawn at 0.162 and 0.1725 on the sleeper
  plane, *inside* that plate. The hit test compared the click point with the drawn position, which
  put the two 0.088 apart; projected through the view that is 0.09 of a block of horizontal error at
  45 degrees and 0.15 at 30, against a 0.10 hit radius. Standing on the track and looking down
  worked; standing beside it and looking across did not, on any of the three slots. Create's own
  top-face slots never hit this because their block's face is where the cursor lands
  (`RedstoneLinkFrequencySlot` is tested at 3.01/16, on the face). The transforms now report the
  **click plane** to the hit test and override `transform` to draw at the fitting, so the comparison
  is exact at every angle and the pad, the item and the hover outline still sit on the ties.
- `/create_railway_engineering pot probe` printed raw language keys instead of words. The command
  and its report were written against a key prefix (`command.create_railway_engineering.probe.`)
  that was never added to either language file, so every line — header, SimuRail link state, speed
  scale, contacts, verdicts — came out as `command.create_railway_engineering.probe.header`. All
  twenty four entries now exist in both languages. The resource check also resolves keys assembled
  as `PREFIX + "tail"` (and the ternary form `PREFIX + (cond ? "a" : "b")`) from now on, in both
  directions, so a command can no longer ship with keys that live only in the code.

- **Frequency slot items were invisible.** Everything drawn at a slot — the two frequency items and
  the full-scale readout — came out at zero size. The slot transform shadowed
  `ValueBoxTransform`'s own `scale` field, which that class initialises by calling `getScale()`
  *before* the subclass constructor runs; the override therefore returned 0 and every
  `transform()` call ended in `ms.scale(0, 0, 0)`. The items had been placed correctly the whole
  time. The transform now assigns the inherited field, and the block entity renderer calls Create's
  `LinkRenderer.renderOnBlockEntity` directly instead of re-implementing it.
- **The slots were too high.** The fitting used to stand on a 1.35-unit pedestal above the ballast,
  which put the pads level with the rail heads. They are now a plate and two low pads lying on the
  sleeper plane, 0.45 model units tall in total.
- **The slot hardware was drawn standing on edge.** Everything in a value box — the item, the
  outline, the label — is drawn in the box's own XY plane, and the slot transform only turned it
  about y, so on a horizontal pad the whole lot stood upright. Create's top-face slots add a quarter
  turn about x after a half turn about y; that is now done here too. This was not only a look: an
  upright item is what a player aims at, while the click is resolved against the block's flat
  selection shape at 4/16, so aiming at the part of the item sticking up put the ray past the pad
  and a filled slot stopped responding — the frequency could be set once and never replaced.
- **The track scale's pads sat a block and a quarter too low.** The slot transform took its surface
  height from the sensor kind, but `addBehaviours` runs inside the block entity's `super(...)` call,
  before the constructor assigns that kind, so the weigh track laid its pads at ballast height —
  under the weighing platform they are drawn on, burying both the pads and their items. The surface
  is now read from the block state, which is also what keeps the settings board from labelling a
  mass scale "m/s".
- **Settings opened without being aimed at.** A track's selection shape is a flat plate at 4/16, so
  every click from above samples the same height no matter what it is aimed at; the old test ignored
  height entirely and accepted a click anywhere on the block. A hit now has to land on that top face
  *and* inside the pad it is aimed at, so looking at the side of the ballast no longer opens it.

### Notes

- Straight level runs only, and not a limitation of convenience: the weighing distribution assumes
  level track, and keeping both sections to the same rule means one run can hold either.
- Without Create SimuRail both sections place and animate but report dashes — there are no physical
  bogeys to read.
- Existing 1.0.0 worlds are fine: nothing about the retarder, its block entity data or the track
  material changed.

## 1.0.0

Initial release.

### Added

- **Retarder Track** — train track that carries a pair of retarder pots between the rails, laid
  exactly like ordinary Create track (two clicks, automatic curve fitting, continuous extension).
  Connections, signals, stations and interlocking treat it as plain track.
- **Retarder Pot** — the same device as a standalone item. Use it on a level straight block of
  track to fit a pair of pots to that block, or anywhere else to place a ground unit that turns
  itself to face the nearest track.
- Level 45° diagonal track is supported alongside the two cardinal axes.
- Four critical-speed steps (3.6 / 4.0 / 4.5 / 5.0 km/h), cycled with Create's wrench.
- Braking applied through Create SimuRail's physical bogeys (optional dependency).
- **Engineer's Goggles** readout: step, critical speed, whether the pot is braking, and how it is
  mounted.
- Wrench removal for pots fitted to existing track.
- `/create_railway_engineering pot probe` — prints the SimuRail link state, the active critical
  speed and the current braking range for the nearest device.
- Mod icon: the retarder track cut out of an in-game screenshot, on Create's blue grid badge.

### Notes

- Retarder Track keeps its pots on level straight runs only. **Curves, slopes and switches are
  laid as ordinary `create:track`**, so a line can run from a straight section into a curve
  without stopping halfway.
- Fitting a pot to existing track (the item) only accepts level, straight, joint-free blocks;
  curves, slopes and switches are refused with a message.
- Without SimuRail the devices still place, animate and report their own state; there is simply
  nothing to brake.
