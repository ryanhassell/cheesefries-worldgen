# Cheesefries’ World Generator 0.15.148

For Minecraft Java **26.4.1**, Java 25, Fabric Loader 0.20.1 and Fabric API 0.170.0+26.4.1.

[Install](#install) · [Build from source](#build-from-source) · [Full modpack](https://github.com/ryanhassell/cheesefries-planet/releases/latest)

## What’s new

The Pocket Atlas keeps the correct land color on dry riverbanks. Frozen water no longer paints snow onto the surrounding plains. Withdrawing a shared survey clears its old map pages, even if an earlier reply arrives late. The server can now send six small survey pages together.

In winter, fast chutes stay open even where the rest of the river runs slowly. When weather history is unavailable after a player returns, the server spaces out snow checks.

Newly generated Heather Moor hilltops can have a weathered outcrop with a trail of smaller rocks downslope. The formation needs a hard-rock crest, a clear downhill run and solid ground in a bounded world. Existing chunks stay as you built them.

## Earlier changes in r163

The Pocket Atlas can reuse the terrain from your last visit to a page while updating the player markers. The server prepares more of the terrain away from the main game thread and retries missing samples. Player dots refresh after a respawn or disconnect.

The Prospecting Table looks for deposits inside the world border, even from home. If the border moves past your target while the table works, you keep your payment. Identify bronze nuggets to learn the ingot recipe. Identify both bauxite and iron to see the blast furnace recipe. Returning players get credit for previous discoveries.

You can hear rain upstream in a canyon before it reaches you. Frozen waterfalls stop spraying, and distant tornadoes no longer scatter debris around you when you respawn. Exploring Blue Grottoes and dry washes also avoids loading chunks just to show an effect.

On a new single-player planet, confirming your starting point twice no longer queues two moves.

A distant storm over a column at the build limit no longer switches off weather effects for the rest of the session.

## Earlier changes in r162

The Pocket Atlas keeps narrow strips of ice and open channels visible across a lake, even where they run diagonally. Opening the page no longer briefly turns an entire square of the lake to ice or open water. Using Delete, Backspace or Shift-right-click on a prospecting chart line leaves any flag underneath it in place.

The ice report now warns you about open water at the edge of a lake even when the regional ice estimate is several centimeters thick. Setting the clock back keeps frost and ice estimates in step with the sun. Snow thaws one layer at a time at chunk edges. Brittle lids on newly generated ice shelf pits stay level with the rim.

Young salmon follow the current on level river stretches. If the downstream chunk has unloaded, they wait instead of swimming uphill.

When a pan wash leaves a trace of color in shallow gravel that’s catching sediment, a few grains drift downstream and settle back onto the bed. Only the person panning sees them. Decreased particles show one grain and Minimal hides the effect.

Changing between Fast and Fancy keeps the current cloud shapes visible while the replacement loads. The game skips rebuilding the layer that’s about to disappear. Gusts crossing the seam of a wrapped planet now sound at the same distance on both sides. Respawning clears thunder queued at your previous position.

## Earlier changes in r161

At a smithing table, use fluorite for a new armor trim color. After recording amber, compare it with shale at the Prospecting Table. Collect a lead ingot to learn the lead boots recipe.

Cumulus clouds stay visible when the edge of a cloud reaches inside your Cloud Distance setting. A warm spell can now melt the remaining snow on a clipped tall grass plant without regrowing the part you cut.

## Earlier changes in r160

The Atlas keeps lake names on the water when you survey dry banks. Lake margins can freeze over a river in winter while fast falls and hot springs stay open. River sources avoid leaving unsupported snow.

Observers detect changes in a Solar Cell’s redstone output. The Prospector’s Guide explains when greisen pockets can form. Brush the dark hollow by tin to recover a sample. Mining destroys the find. Pocket settings on older saves stay as you left them.

## Earlier changes in r159

The Prospector’s Guide shows both gallium circuits after you record a Gallium Nugget. Match Tin with Greisen for brushing instructions. The uranium page waits for the matching discoveries before naming lead or teaching the Fever Thermometer recipe.

The Atlas now keeps small surveyed bogs, inland deltas, swamps and volcanic features visible when a survey finishes among peaks.

On older planets without a saved pocket setting, brushable pockets stay off until the owner opts in. Operators can check the current and next settings with `/planet pockets status`. Back up the world first. The single-player owner or dedicated server console can preview `/planet pockets enable`, then use `/planet pockets enable confirm` and restart. Omit the slash at the console. Only newly generated terrain is eligible. Use `disable` in place of `enable` to turn future generation off. Explicit preset settings stay locked.

## Earlier changes in r158

Craft a Solar Cell with a daylight detector and a gallium nugget. Its redstone signal follows sunlight, shade and clouds. For a Heat Switch, place a gallium nugget between two brass ingots, with a glass pane above and redstone dust below. It supplies power 15 while solid, cuts power at 30 °C and resets at 28 °C. Try a lit campfire beside it in a cool, shaded place.

Look for a dark recess in greisen next to tin. Brush it for a single find. Mining it destroys the find. Enabling pockets leaves existing mines and partially generated terrain unchanged.

The Atlas can show a small meadow once you finish surveying it. Spare blank maps and glass panes are safer when you disconnect after moving them around the cartography table.

## Earlier changes in r157

Each worn chromium trim reduces armor wear from hits by 5% on average, up to 20%. At a short quartzite ridge, hold the hand lens with a compass in your other hand and inspect the base. An exposed mineral contact can give a third glint. Picking up a dark nodule unlocks Neighbors in the Deep in your field notes.

Mining a lined tree hollow returns the nest or wood chips even after a bird moves in. Collect the eggs before mining to keep them.

The Atlas leaves narrow rivers and ice visible beside grass and rock icons. New bogs leave space for cotton grass, riverbanks protect reeds and cane, and driftwood can catch against exposed stones.

## Earlier changes in r156

Place a fresh salt pile beside your path to thin snow and thaw exposed ice within two blocks over time. Natural salt flats stay as they were. A waterlogged pile pauses until it dries. Blue ice can refreeze meltwater. Pick up and place an old pile again to activate it.

Each ruby-trimmed armor piece adds half a health point to your maximum. Wearing four pieces gives room for one more heart. Heal to fill it.

The Atlas preserves narrow openings in lake ice and strips of ice in open water. Resizing the window no longer leaves an old flag position active. After dragging the Globe over a pole, double-clicking a place keeps it in view. Underwater meander bars now stop when a channel enters a lake.

## Earlier changes in r155

A personal Atlas flag hidden under an ore seal or a wildlife mark is protected from Delete. You can still select exposed flag pixels. River labels favor surveyed channels over nearby banks.

You can craft a wall thermometer or barometer without mercury. Start with three gallium nuggets, one tin nugget and a glass bottle. Add a brass ingot and two glass panes for a wall thermometer, or three brass ingots and one pane for a barometer.

Lead blocks now shield you from the strongest nearby uranium deposit in the game. Each block in the way halves its contribution. Open parts of stairs and slabs leave gaps. Other deposits, radon and the contents of your inventory still count.

## Earlier changes in r154

Cut a block of laterite at a stonecutter to make **soft laterite bricks**. Use a shovel while they are soft. Leave open sky above or beside the block to let it harden permanently. Mine the hardened bricks with a pickaxe and use them for stairs, walls and slabs. Natural laterite stays as it was.

Closing a Prospecting Table as a paid map finishes now updates your remaining emeralds and compass correctly. When you disconnect while carrying unused blank maps or glass panes from a survey at the cartography table, they return to available inventory space.

Salmon and pond wildlife avoid alkaline lake water while freshwater inlets stay available. Newly loaded ground needs local snowfall to gain powder. Shoreline ice waits for the weather clock to finish catching up before it melts.

## Earlier changes in r153

On new planets, look for pale **kaolin** pockets in granite six to nine blocks below warm, rainy ground. Dig the clay with a shovel, fire it in a furnace and craft four polished blocks into four bricks. Each finish comes in slabs, stairs and walls.

On an existing planet, promote a novice prospector to apprentice. The new offer starts at two emeralds for four kaolin blocks. Villagers who already reached apprentice keep their saved offers. Old planets keep their generation settings.

Taking the whole iron nugget stack after smelting chromite or bauxite and recycling a tool now credits the ore discovery. Taking only the ambiguous part of a mixed stack leaves the sample unidentified.

After identifying garnet, pan an unworked garnet beach to see a brief patch of wine-red grains on the sand when you succeed. Only the successful player sees it. The sand itself stays untouched.

A channel above a river no longer picks up extra spray and sound from the lower current. Pooled splashes require local heavy rain.

## Earlier changes in r152

The cartography table returns spare empty maps and glass panes when you disconnect after copying or locking the last survey. If your inventory is full, the overflow drops as usual.

Salmon check the space where fry will hatch before laying eggs, including waterlogged roots. On wrapped planets, matching locations on newly generated ice shelves now agree on powder snow and the brittle ice above pits. Existing chunks stay as saved.

Increasing Cloud Distance while moving now schedules newly visible tiles earlier. Skipping a cold night no longer lets open water start freezing while the weather clock is catching up.

## Earlier changes in r151

Compare a **tested peridot** with an exposed flow. Hold the gem in your off hand and use the Hand Lens on the basalt next to the nodule. Look for one glint for a neutral reading, two beside exposed peridotite and three beside visible crystals. Covered edges stay hidden.

Craft four **Fuse Cord** pieces with saltpeter, redstone dust and two string. Lay a path on level ground and light the first piece with flint and steel. Each piece sends a short redstone pulse as it burns away.

Kilns now account for fractional fuel time across reloads. Lightning near a wrapped world boundary uses the closest copy of the strike for sky flashes and fallback bolts.

## Earlier changes in r150

Craft a **Lead Block** from nine lead ingots. Bright lead dulls over time. Water or rain can give dull lead a white bloom. Salt advances the finish one stage, honeycomb preserves it and an axe removes wax or scrapes back one stage. Use a stonecutter for cut blocks, stairs and slabs. Only bright, unwaxed, uncut blocks convert back to ingots.

Combine a **zinc nugget** with a **honey bottle** to make **Calamine Salve**. You keep the glass bottle. In game, one application clears current Poison and halves the duration of new burns for two minutes. An existing fire keeps its timer.

Gale Steppe dunes and hollows now check for water above the ground before changing a riverbed.

## Earlier changes in r149

Surround one loose sapphire with eight glass blocks to craft eight **Sapphire Glass** blocks. They resist explosions and need Silk Touch to collect. Taking the result identifies the sample. A visitor’s rejected clicks at a brewing stand no longer cost the brewer a discovery. Charged Mica Capacitors moved by a piston now power devices through the block in front.

Salmon descend toward the gravel when digging a nest and avoid taking shelter inside river rocks. Resurvey shallow lakes in the Atlas to see seasonal ice even where the water was just one block deep.

## Earlier changes in r148

Brew a **Jade Antidote** with one loose jade gem from serpentinite and up to three Awkward Potions in a fueled brewing stand. Each drink protects you against new Poison effects for four minutes. Existing Poison runs its course. You can also make splash potions, lingering potions and tipped arrows.

Creative players with full inventories can safely swap stacked buckets at the kiln without losing fuel.

## Earlier changes in r147

Mine greisen around tin deposits with a pickaxe for a chance at a **Mica Flake**. Fortune improves the odds. Silk Touch keeps the rock intact.

Craft a **Mica Capacitor** with tin, mica and tin across the top, redstone dust on each side of an empty center, and three stone blocks along the bottom. Point the arrow toward the output. A pulse at the back charges the front to 15. Use an empty hand to switch between 1.5, 3 and 6 seconds of fading power.

Granite-hosted uraninite can now make adjacent uranium glass fluoresce at night outside a natural uranium field. Narrow streams stay connected on the Pocket Atlas where the survey shows continuous water. A full inventory no longer locks a shared survey before you can take it. Interrupted salt crafting now protects the ingredients and any paid result.

## Earlier changes in r146

Craft a **Fever Thermometer** with three gallium nuggets from blasting raw bauxite, one tin nugget, a glass bottle and a brass ingot. Use it in either hand to sample your radiation dose. Read the height of the bar and use it again to refresh. A borrowed thermometer starts blank for its new reader.

The wonder locator now accounts for water above the terrain when suggesting a destination. Interrupted smithing with mineral trims keeps track of the items you paid for, including when a player dies with the result on the cursor or logs out before taking it.

## Earlier changes in r145

Craft four blocks of Cave Onyx in a square to get four Polished Cave Onyx blocks. For an upward bubble lift, place plain peridotite under a shaft filled with water source blocks.

Waterfall searches measure the center of the reported block, including at the edge of the search radius. Buying the last field page or journal from a Naturalist now returns leftover payment to available inventory slots on logout.

## Earlier changes in r144

Smith a loose gem into a piece of armor with a trim template. Each sapphire trim adds 0.05 water movement efficiency up to the normal cap. Each opal adds 0.25 Luck. Each jade trim shortens a fresh Poison dose by 10%, up to 40%. Equipping jade after a bite leaves the current timer alone.

A working prospector’s survey keeps its original scale. Paper can no longer consume the chart and lose its recorded reading. You can still copy it with a blank map, lock it with glass or add the site to your Atlas.

The salt flats locator checks that the destination is above the pan and inside the biome when available. After a jump in world time, seasonal ice waits for the weather simulation to catch up before it freezes or thaws further.

## Earlier changes in r143

Hover over a prospector’s chart before you buy it. An aqua note appears if your own records show the same mineral at the X or within 64 blocks. It also works on charts in your inventory. The note describes a previous find and says nothing about how much ore remains.

Pick up aged bronze or silver to learn the recipes that keep that finish as you shape the metal. Use honeycomb on a cut piece to keep its color. A Health Boost or Glowing bottle on your cursor at the brewing stand is now handled before death drops or logout.

## Earlier changes in r142

Craft one platinum ingot with an eligible tool or piece of armor. The plated item can survive a drop in lava. Ordinary fire and the despawn timer still apply, and wearing it gives no lava protection.

Hit an undead creature with a silver sword or silver arrow. Pale sparks signal a six-second opening. The next hit that takes health deals 50% more damage, even if a friend lands it.

Taking a telescope off its stand with a full inventory now returns it safely. The blast furnace also accounts for the stack on your cursor when you die or disconnect.

Cloud detail updates during vertical flight, and a trace of snow no longer hides light rain in mixed showers.

## Earlier changes in r141

Add one loose ruby to a fueled brewing stand holding up to three Awkward Potions. A Potion of Health Boost makes room for two extra hearts for three minutes. You’ll need to heal to fill them. Add gunpowder to make a splash potion and dragon’s breath to make a lingering potion. To record the discovery, add the ruby by hand last and leave it in place until brewing finishes.

Tornadoes now count debris already in the air when the server turns the clock back. This prevents a second burst of particles after a time correction.

## Earlier changes in r140

Closing a Lead-Lined Chest on death or disconnect now accounts for the stack on your cursor. The blast furnace has hover hints for the empty flux slot and lower output, without revealing unidentified samples.

A cast that misses an active salmon run can pick it up after the bobber drifts into the run. Successful readings stay limited to one per cast.

Light rain no longer disappears when the server repeatedly adjusts the clock by two ticks.

## Earlier changes in r139

Brew a Potion of Glowing with loose fluorite and up to three Awkward Potions. Put one fluorite into a fueled stand by hand after the bottles and leave it in place until brewing finishes to record your discovery. The full dose outlines the drinker for ten seconds. Use gunpowder for a splash potion and dragon’s breath for a lingering one.

The Pocket Atlas keeps dry shore symbols off mapped water and lake ice. At high elevations just under a low cloud base, ordinary snowflakes can now appear in the space between you and the cloud.

## Earlier changes in r138

Disconnecting during a Naturalist Table binding, an Atlas chart transfer or a field trade now settles the items before the player save. Leave room for returned items. Death follows the world’s inventory rules.

At the Prospecting Table, put jaspilite and skarn in either order and choose Compare. You keep both rocks. The clues depend on which metals you’ve discovered. Match both red or both blue gemstones to their host rocks in one guide for tips on loose stones uphill.

Salmon can recognize flowing water at narrow bends where a one-block drop is easy to miss. The Atlas checks nearby symbols first when laying out dense pages, keeping the same placement order.

Small zoom changes on the bounded planet map now request enough weather data to replace the previous globe forecast. A time skip that crosses a warm spell and finishes cold no longer melts generated snow during that intermediate step.

Customizing a new Small or Medium planet to a larger grid leaves soda inlet corrections off for the larger size. Existing planets keep their saved choice.

## Earlier changes in r137

A disconnect now returns uncut Woodcutter logs and items on your cursor before the player save, subject to available inventory space. Death follows the world’s inventory rules. The Kiln keeps its fuel, inputs and remaining output. The Woodcutter discards the unpaid preview.

The Prospecting Table shows how many plain emeralds and compasses you have when an order is short. Named items and lodestone compasses stay out of the count. Two polished jaspilite slabs or two schist flagstone slabs in separate crafting slots make one matching full block.

## Earlier changes in r136

Use a loose **sapphire**, **jade** or **opal** with armor and a trim template at a smithing table. Previewing the trim keeps an unknown sample unidentified. Taking the finished armor teaches you the gemstone. Each piece of sapphire-trimmed armor you wear adds 0.05 to water movement efficiency, up to 0.20 for a full set. The usual limit of 1 still applies with Depth Strider.

Each piece of opal-trimmed armor you wear adds 0.25 Luck, up to 1 for a full set. Try fishing in open water for a better chance of treasure. You can mix opal and sapphire pieces to benefit from both.

Wear jade-trimmed armor before exposure. Each piece cuts the duration of a new Poison dose by 10%, up to 40% for a full set. Poison keeps its strength. Putting on armor leaves an active dose unchanged, and staying in mercury can refresh it.

Use Wood Chips inside an accessible empty Tree Hollow to give nesting birds a bed. Retrieve the lining with an empty hand after removing any eggs. Swapping an unfinished map into a cartography table now clears stale copies of the previous survey chart.

Change Cloud Distance while clouds are off and the new distance applies as soon as you turn them back on. If the client disables local weather after an error, the sky no longer holds on to the last storm’s darkness.

## Earlier changes in r135

At a smithing table, combine a loose ruby with armor and a trim template for a crimson inlay. Taking the finished piece identifies an unknown ruby. Each piece you wear adds half a health point to your maximum. Four pieces make room for one extra heart. Heal to fill it. Taking a piece off removes its extra capacity. Bamboo blocks and stripped bamboo blocks now work as legs in the Woodcutter recipe.

The Atlas keeps prospecting markers visible near the page edges. The Globe’s 2D map now targets the visible flag when deleting overlapping waypoints, including during a pan or zoom. When the target is loaded, new prospecting charts measure depth from the current surface after digging or building.

Moving from rain to a dry area no longer starts fresh rain drips under leaves while the client waits for local weather. Residual drops from wet leaves can still fall. Puffy Voxel clouds skip rendering storm sections entirely outside the camera’s view.

## Earlier changes in r134

Locking a surveyed map with a glass pane now keeps the notes you recorded at the Prospecting Table. This protects new locks. It cannot restore notes lost on older maps.

Nine platinum ingots make one **Platinum Block**. Mine it with an iron pickaxe or better, craft it back into nine ingots or build a beacon base with it. In a stonecutter, local rock such as limestone or mica schist now yields two stone slabs, one stone stair, one stone brick block or one cobblestone wall.

Crossing dimensions clears the old storm’s sky shading and distant weather cues. When you leave a blizzard for calm snowfall, the old warning can no longer keep freezing you for up to ten extra seconds.

## Earlier changes in r133

Master prospectors can now chart deposits near the edge of a map. When a survey finds a suitable deposit there, the map shifts to keep the marker on the page. Merchants still need suitable ore in their local survey area.

Craft nine tin ingots into a **Tin Block**, or turn it back into all nine ingots. Use a stone pickaxe or better to collect it. Bronze ingots and fresh bronze blocks unlock their storage recipes. Collect an unwaxed bronze or silver block to learn how to preserve that finish with honeycomb.

Initial snow estimates use average daily sunlight. When older snow data first catches up with the calendar, a long storm counts once and its temperature applies for the duration of the storm.

## Earlier changes in r132

In the Prospector’s Guide, select a survey mineral you’ve found on your planet. Click **Atlas** or press **A** to center your newest recorded site for that mineral in the current dimension. **Esc** returns to the guide. A borrowed guide or a purchased chart alone won’t reveal a site.

Recipe unlocks now show a book icon when the result picture would give away an unidentified sample. Picking up a finished silver ingot teaches the storage block recipe. Picking up a fresh, unwaxed silver block teaches the reverse recipe.

Snow accumulation follows the local season, including after time skips. Previously, some snow calculations advanced ten times faster than the season calendar. Rapids in sandy channels keep their original bed height between boulders in newly generated terrain.

## Earlier changes in r131

When your inventory is nearly full, shift-clicking copies at a Cartography Table stops before spending a map on a pair you cannot carry. Dying with the Prospecting Table open now lets Minecraft apply the normal death and inventory rules to your items, including a paid chart.

Woodcutter log fences and gates now belong to Fabric’s common wooden fence and gate categories, so recipes in other mods can recognize them. An old blizzard or freezing rain report can no longer keep adding ice after its forecast expires.

## Earlier changes in r130

The Atlas keeps the original data on each chart when adding another map. If an old chart is unreadable, the Cartography Table leaves both inputs alone. An untested mineral uses a neutral map icon wherever the lead would otherwise show the specimen. Hidden tooltips stay hidden. Container tooltips also respect the reader's mineral discoveries.

The Woodcutter recipe accepts date palm logs for either leg. The Magic Mirror checks the arrival space for hazards such as magma and lava before returning you to a bed or anchor. If the fallback is also dangerous, the trip cancels.

At short Cloud Distance settings, moving while the slider settles could leave a gap in the sky. Fast and Puffy now check newly visible tiles during the transition. Soft Volumetric can skip an obsolete refresh when you double back.

## Earlier changes in r129

At a **Cartography Table**, put a prospecting map above your Atlas. Take the updated Atlas and keep the original map for **Check X**. Press **J** in the Atlas to jump to the newest lead and cycle between targets. **Shift+J** goes back and **R** returns to you. A red X marks an unverified lead, even on unexplored parchment.

Use the **Woodcutter** to make bark-covered fences, gates, stairs, slabs, buttons and pressure plates. Craft it with an iron ingot above a row of three planks and a log beneath each end. The **Kiln** fires building materials twice as fast as a furnace. Place three bricks across the top row and a furnace between two bricks in the middle row.

Craft the **Magic Mirror** with a glass pane in the center, silver ingots to its left, right and above, and an ender pearl below. Hold use for one second to return to your spawn. It recharges in 30 seconds.

## Earlier changes in r128

Fixed a rendering error that could close Minecraft when a wind streak or tornado appeared with Improved Transparency on. Both effects keep their translucent layers. Salt reflections use the same corrected rendering path. Your graphics settings stay as you left them.

A master prospector can now offer a chart when short grass or a layer of snow covers solid ground above the deposit. **Check X** at the Prospecting Table recognizes the same sites. You still need a suitable deposit.

Furnace and blast furnace recipe hints now keep untested silver and zinc hidden. When you discover a mineral, an open recipe search refreshes without retyping the query.

New frozen ocean chunks can join the top of an iceberg to the ice below. This closes a one-block water gap where both parts form over deep water. It leaves existing chunks and shallow shores alone.

## Earlier changes in r127

Switch clouds back on after a long pause and the current cloud bank returns immediately. Changing cloud styles while the world is paused releases the previous style’s buffers and cancels its unused uploads. Long sessions and large clock jumps no longer restart a quiet cloud cell’s cooldown.

Blizzards and sandstorms stop adding gust sounds during `/tick freeze`. Running water at a drop needs a valid, loaded source before it can throw spray. Breaking through seasonal brittle ice restores the water and sends one block-break vibration.

An untested nugget in your off hand can no longer reveal a match through the hand lens. Test the sample at a Prospecting Table first. The lens checks what the player holding it has learned.

Planting an indicator flower in a garden can still teach its field-guide entry. It won’t mark the garden as a natural deposit. Removing or replacing the plant clears that location’s exclusion.

## Earlier changes in r126

Study quartzite at a Prospecting Table. Add greisen or calcite in the other slot and choose **Compare**. Either order works and you keep both rocks. The notes name only metals you have already discovered. Switching samples while a reply travels to you clears the old comparison.

New charts warn you when the red X may point more than 64 blocks underground. **Check X** searches the first 64 blocks below the current surface. A deeper deposit can still be there.

Combine one saltpeter, one sulfur and one charcoal in any crafting grid to get two gunpowder. The blast furnace waits for a successful smelt before it spends fluorite or pays out a byproduct.

Clouds over sustained rain and snow can form in connected patches without waiting for the usual slow growth across clear sky. A single wet observation cannot trigger the fast growth. Changing dimensions with clouds turned off clears the old cloud geometry. The client also spends less memory matching overlapping cloud shapes as they fade.

Storm sounds follow shelter at eye level. Thunder and wind loops stop when the weather system switches itself off. Traveling far within the same world keeps expired storm effects quiet. A nearby active funnel can still trigger a warning as it moves away. Waterfall audio changes as you pass behind the falls or dive into the pool.

Ground frost now checks the local temperature before it forms. Mining a seasonal brittle ice lid over a pond can restore the water below. The Atlas shows frozen surfaces under deep snow, and the Globe reports the weather under your pointer over raised mountains.

## Earlier changes in r125

A paid chart and the inputs still in your Prospecting Table now return to your inventory if you disconnect before collecting them. If your inventory is full and the items cannot stack, check the ground where you disconnected.

You can pay a beacon with a silver or platinum ingot. Full silver storage blocks count toward the pyramid, including tarnished and waxed blocks. Cut blocks, stairs and slabs do not count.

To brew Luck, put up to three Awkward Potions in a fueled brewing stand, then add one loose opal. Add the gem by hand as the last ingredient and leave the brewing stand undisturbed to record the sample when brewing finishes. One gem brews the whole batch. Gunpowder turns a drink into a splash potion. Dragon’s breath turns the splash version into a lingering potion.

The two beads in a cave pearl pair sit farther apart. Bring a torch to see them through the water.

Snow under a new glass roof can still melt, but it stops getting deeper. Discarded blizzard flakes stop taking up particle slots. Old showers that have already faded on the server stay clear when you join on a slow connection. A tornado releases you when you reach shelter or move clear of its reach. River spray ends where the water freezes, dries up or leaves the loaded area.

## Earlier changes in r124

New Planet worlds can have small pockets of banded agate with rock crystals in cave walls. Use an ordinary pick for loose shards or Silk Touch for a whole cluster. Put one shard above two copper ingots for a spyglass. Shards can also take the place of quartz in observers, comparators and daylight detectors.

Older planets keep their saved geology. In both old and new Planet worlds, take a Gold Pan to natural Quartz Pebble Sand under one or two blocks of coastal water. Keep your head above water and pan the same spot for four seconds. A qualifying stretch can yield one loose shard or a piece of banded agate, shared by everyone in the world. Try another stretch of coast after a find.

The Prospecting Table checks a loaded deposit again before spending your emeralds and compass. If the last natural ore there was mined, it searches up to three more columns in the background. If all four are depleted, order the same mineral again while the table is open to try another set. It can still draw maps of distant terrain without loading those chunks. Prospecting discoveries and Atlas pins now stay with the connection that supplied them.

Clouds release references to the last world on disconnect. The renderer rejects partially uploaded cloud tiles and aligns overlapping edges as shallow storm clouds change shape. Tornado debris can return after a resource reload. Freezing game time stops repeated hail impacts and volcanic launch sounds. The optional extra salmon spawns now check which river owns the bend.

## Earlier changes in r123

Cut one laterite into one soft laterite brick block at a stonecutter. A shovel lifts soft bricks quickly. Place them with open sky above or beside them and they gradually harden. Use a pickaxe to collect hardened bricks, then craft or cut them into slabs, stairs or walls. Two slabs make a full block again. Salt and wax have no effect on drying.

Look for bauxite in laterite and bands of cave onyx in flowstone on new planets. Existing worlds keep their saved geology, even in unexplored chunks. At a crafting table, surround a garnet with eight blocks of jaspilite or eight blocks of mica schist. The result is eight polished jaspilite blocks or eight schist flagstones. Both have stairs, walls and slabs.

The Prospector’s Guide now waits for you to discover a related mineral before naming it in another entry. Use salt on eligible copper and bronze blocks to advance the patina one stage.

Place a fresh pile of salt beside a winter path. On random ticks a dry pile thins nearby snow one layer at a time and thaws exposed ice within two blocks. Keep the pile on solid ground beside the ice. Packed ice, blue ice and snow blocks stay intact. Natural, pre-existing and waterlogged piles stay quiet. Snow can fall again and water can refreeze.

The Atlas reuses an unchanged page when a player travels outside the map area. Map printing takes fewer calculations along rivers and ice. River particles follow surface drops. Ice samples the two most recent weather days. After an interruption, tornado debris waits for the funnel to return.

## Earlier changes in r122

Prospecting Tables search the planet for chart targets in the background, including deposits far outside loaded terrain. Leave the menu open for delivery. Closing during the search cancels the order, and an unsuccessful search costs nothing. New planets make an extra placement attempt for scarce opal, jade and platinum where the host rock fits. Older planets retain their deposit layout.

Craft a Bird Nest with three sticks and wheat, or a Tree Hollow with flint and a log. Add Mobs for local birds that visit them. Light rain is easier to see. Clouds, ice and thaw calculations follow the same local season, including when you return to an area. A second season skip waits until the first clock change has finished. Survey charts near map edges now line up with the sampled ore chunks.

Changing worlds now clears the previous tornado positions before the next render. An open Atlas drops a selected paw print if its sighting is removed, moves or belongs to another dimension.

## Earlier changes in r121

Your Atlas now surveys up to 135 nearby chunks, five times the previous area. It fills the nearest terrain first and adds more as chunks load. Your existing Atlas, pins and discoveries carry over. Revisit older routes to widen them.

Look for compact prospector workshops in each of the five village styles. A survey banner marks an occupied workshop. Abandoned villages can have weathered, empty workshops. Explore new chunks to find them in an existing world.

All 11 nugget types now follow the discovery rules. The Prospector’s Guide has its own cover, including on existing copies. Look for rose campion, yellow violet, tufted alyssum and milkvetch in the field. Picking or inspecting a flower opens its field note.

Fresh snow in a loaded area needs local snowfall strong enough to show flakes. The ice halo respects cloud distance. Standing in quicksand now sinks you slowly. Sprinting and jumping pull you deeper. Hold sneak and move toward a clear, level bank to climb out.

## Copy a prospecting map into an Atlas

Hover over a prospector's chart before buying it. An aqua line tells you if your own records place the same mineral at the X or within 64 blocks. You can also check a chart in your inventory. A past find says nothing about how much ore remains.

At a cartography table, place the **prospecting map in the upper slot** and the **Atlas in the lower slot**. Take the updated Atlas, then collect the original chart. You can still use that chart at a Prospecting Table to check the X. Shift-clicking works too.

Open that Atlas in the Overworld and press **J** to center the newest chart. Press it again to cycle through older charts, or **Shift+J** to go back. **R** returns to your location. The red X beside an ore seal marks a lead, separate from a verified discovery. Copying a chart reveals no surrounding terrain and grants no mineral knowledge. The normal **O** overlay toggle applies to chart marks too.

Each book holds up to 256 different targets. A duplicate, full book or unsupported chart leaves the output empty. You can share a marked Atlas with another player.

## Woodcutter and kiln

Place an iron ingot above the middle of a row of three planks. Put a log under each outer plank to craft a **Woodcutter**. The recipe appears when you obtain iron.

Insert an unstripped log or bark-covered wood block, select a shape, then take the finished pieces. The bark matches the input. One cut uses one block. The ten Overworld log families, date palm, bamboo blocks, crimson and warped stems and their hyphae all work. Closing the screen returns uncut material.

| Cut | Pieces per block |
| --- | ---: |
| Fence | 3 |
| Fence gate | 1 |
| Stairs | 4 |
| Slab | 8 |
| Pressure plate | 2 |
| Button | 4 |

To craft a **Kiln**, put three individual clay bricks across the top row and a brick, furnace and brick across the middle row. You unlock the recipe with your first brick. Use ordinary furnace fuel. Sand, clay, clay balls, netherrack, stone, local rocks such as shale, peat, resin clumps, colored terracotta and other building materials fire in half the usual time. One coal makes eight glass in forty seconds. Hoppers can feed materials from above and fuel from the sides, then collect the results from below.

Data packs can extend the `realistic_worldgen:kiln_inputs` item tag. Each input needs a smelting recipe. The kiln uses its result and experience value.

## Overview

Create a planet with a coastline, river network and its own seasons. The terrain model links tectonic plates to mountains and basins, then follows water downhill through rivers, lakes and caves.

- Choose Small, Medium, Large or Very Large. Each world is a bounded square with an ocean buffer.
- Explore layered rock, mineral deposits, volcanoes and local weather.
- Play with the vanilla biome palette or add Biomes. Add Mobs separately for wildlife.

## Rivers and shores

River and Frozen River now follow the water temperature. Five former color variants load as River when an existing pack no longer supplies the old biome. The sediment still comes from the terrain. Open water takes precedence over a patch of land in the same sampling area, and marshes keep a solid bed below the water.

## Clouds and ice shelves

Snow now retreats in patches on open ground. Soft Volumetric skips a one-time calculation when the first cumulus cloud appears and discards obsolete work after changing views.

Soft Volumetric compiles its large shader in the background. Puffy Voxel can appear briefly while it loads. If sustained rendering exceeds the GPU budget, the game can also fall back to Puffy Voxel. The style and distance controls stay in Video Settings.

Set **Cloud Distance** in Video Settings to control how far you can see clouds in all three styles. Each chunk adds 16 blocks of horizontal range. The sky adjusts smoothly while the terrain render distance stays the same. Use **Clouds** to switch clouds off entirely. Moving the cloud distance slider out and back while Soft Volumetric is updating skips a redundant pass over the sky.

Look for cracked ice among the snowdrifts on newly generated ice shelves. The middle can give way on the first step and drop you into a deep, blue-bottomed hollow. Take the firm snow around the rim to cross safely. Existing chunks keep their original surfaces.

## Reading a planet

Craft a **Magic Mirror** with a glass pane in the center, a silver ingot above it and on each side, and an ender pearl below. Hold use for one second to return to your current spawn point. Release early to cancel. The mirror works across dimensions and leaves a charged respawn anchor intact. If your bed or anchor is missing or obstructed, you return to world spawn. The mirror recharges in 30 seconds.

The Atlas remembers where it drew waves at each survey resolution. If you zoom out and return to the same surveyed water, the waves settle back into place.

The Atlas skips redundant redraws when nearby water and ice match the survey.

When two flags overlap in the pocket Atlas, hovering or deleting a flag now targets the visible one.

**Anemometer.** Put a ruby or sapphire in the center of a crafting table and a brass ingot on each of its four sides. Place the block and use it to see wind speed, which way the wind blows and the peak gust. The local weather model reports outdoor wind even if you mount the instrument indoors. A comparator reads 1 in calm air and gains a step for each 2 m/s of peak wind, up to 15. A reading of 0 means the instrument has no current data. A comparator can also read the instrument through a solid supporting block.

**High-wind alarm.** Place a comparator facing away from the anemometer. Leave it in compare mode and put a redstone block against one side. Place a bell directly in front of the comparator. The bell rings when the signal rises to 15 (a sampled peak of at least 28 m/s). Without the side input, even calm air powers the bell. Strong wind alone can trigger this alarm, so it doesn’t confirm a tornado.

**Wall instruments without mercury.** At a crafting table, combine three gallium nuggets, one tin nugget and a glass bottle with the parts below in any order. Blasting raw bauxite can yield gallium. Picking up brass unlocks both recipes.

| Instrument | Brass ingots | Glass panes |
|---|---|---|
| Wall thermometer | 1 | 2 |
| Barometer | 3 | 1 |

**Barometer.** Put a mercury bucket in the center of a crafting table, a brass ingot above it and on each side, and a glass pane below. Mount the dial on a wall. Use it to check sea-level pressure in hPa and see whether it is rising, steady or falling. A comparator reads from 1 to 11, with 6 near standard pressure. If a fresh reading is unavailable, the needle holds its last position and the signal drops to zero.

With storm warnings enabled, stand still for a second and use the barometer to check the nearest warning. If it tracks a tornado or hurricane passing within 600 blocks of you in the next five minutes, the reading includes its distance and bearing. Falling pressure alone cannot confirm a storm. A pressure-only reading does not guarantee safety.

**Wall thermometer.** A comparator against the thermometer or its supporting wall reads the temperature in four-degree steps. The signal crosses from 4 to 5 as the air warms to 0 °C. Both instruments refresh about every five seconds. Use either for an immediate reading.

**Solar Cell.** Combine a daylight detector and one gallium nugget anywhere in the crafting grid. Place it outdoors and connect redstone dust. High sun and a clear sky give the strongest signal. A passing cloud can dim the output even before rain. Shade reduces it and night turns it off. Allow two seconds for a new reading. Use a pickaxe to recover the cell.

**Heat Switch.** Pick up brass to unlock the recipe. Put a glass pane above a gallium nugget, redstone dust below and a brass ingot on each side. The solid switch supplies power 15. It melts at 30 °C and cuts power until it cools to 28 °C. Direct daylight under clear skies adds 8 °C. Touching fire, lava, magma or a lit campfire keeps it off. Try lighting and extinguishing a campfire beside it under a cool roof. Allow two seconds for a reading. Recover the switch with a pickaxe.

**Galvanic cell.** Craft one with three zinc ingots across the top row, salt in the center and three copper ingots across the bottom. Use the cell with both hands empty to read its last sample. Dry gives 0, rain or fresh water gives 7, and salt water or water touching a cell in an ocean biome gives 15. For a rain alarm, keep the top exposed and all six faces away from water. Allow about five seconds for the signal to update.

**Lead shielding.** Craft nine lead ingots into a block and build between yourself and a uranium deposit. Each lead block in the way halves that deposit’s contribution to your dose. Cut, aged and waxed lead work too. Gaps in stairs and slabs let the field through. Only the strongest deposit is checked, up to 24 cells from you. Other deposits, radon and uranium in your pack still count. The Geiger counter still points out the deposit.

**Lead boots.** Stand on a riverbed to cut the current’s push by 70%. Swimming upward takes longer. Remove the boots before trying to surface in rapids.

**Underwater mining.** Try a bronze pickaxe on submerged stone or a bronze shovel on gravel. They keep their dry mining speed when you stand on the bottom. Floating still slows you down, and you still need air. Aqua Affinity gives no additional speed with these two tools. Lead boots are optional.

**Rapids.** The light spray above rapids breaks into droplets. Switch off Rapid Spray in the water particle settings to keep ordinary splashes. Minimal particles also skip the new spray.

Seasonal colors and snow cover now refresh in smaller batches as you travel. After a long jump, seasonal updates start with your immediate surroundings.

**Globe.** Place your Globe and right-click it to open the planet view. Globes from earlier saves work without recrafting. To make one, center an empty map in a crafting table, put copper ingots above it and on both sides, and place a plank below it.

The illustrated Globe shows coasts and lakes at a distance. Its **Glow** switch hides the blue rim. Use **Clouds** to hide cloud cover and weather symbols. Both choices are saved. Trees and waves appear only when you zoom in to 1.75×. Zoom in to see river valleys take color in the relief. You can turn and zoom the Globe while your first survey loads. The view keeps moving as the survey arrives. Drag to turn the planet. With animations enabled, flick and release to let it spin, then grab it again to stop. Scroll to zoom, click a place to inspect it or press **R** to recenter. **V** switches between globe and regional views, **L** cycles layers, **T** toggles the weather and **O** opens settings.

**Telescope.** Stack a Brass Hand Lens, a brass ingot and a silver ingot vertically, in that order from top to bottom. In first person, hold Use to look through it and sneak for stronger magnification.

**Telescope Stand.** Put three planks across the bottom row, a stick in the middle and a brass ingot above the stick. Place the stand facing the sky you want to observe. Right-click it with a telescope to mount it. Hold Use with an empty hand to look around and release to stop. Sneak while looking for a closer view. Sneak-right-click the stand to take your telescope back.

**Atlas.** Combine a book and an empty map, then use the Atlas to open your field map. Drag to pan, scroll to zoom and click the compass to recenter. Use the arrows beside **Key** to browse 41 symbols, including gorges, deltas, salt flats and peat bogs. Grass tufts mark plains and wildflowers mark meadows. Waterfall symbols mark falls along rivers you have surveyed. Zoom in to separate nearby features. At close range, the Atlas uses brighter turquoise ink for surveyed water in the Clear River biome. Shorelines update as nearby chunks arrive, even with the page held still.

The Atlas and Globe share discoveries and pins. Right-click the map to pin a spot. Shift-right-click a pin or hover and press **Delete** to remove it. Pins stay on this computer. In the Atlas, press **L** to toggle labels. Click a landmark name to rename it, then press **Enter** to save or **Escape** to cancel. Save a blank name to restore the original.

With Mobs installed, paw prints show where you first observed each animal form. Select a paw for the name and coordinates, or locate the sighting through *Fauna Minecraftia*.

**Canyon wren nests.** Search newly explored dry rockfalls for a narrow shelf with a wall behind it and a drop in front. Nests can contain one to three eggs if Mobs is installed and the server has `customSpawnRates=true` in `config/cheesefries-mobs.properties`. With the default settings, the nests are empty.

## Prospecting Table

Craft the table in two columns. Put paper on the left and flint on the right in the top row. Fill the two rows below with planks. Place the table and right-click it. Use one item per slot and empty your cursor before pressing a button. Shift-click to move an item into a free slot. Closing the table returns your items or drops them at your feet if your inventory is full.

### Your first discovery

Gold, copper and iron nuggets from vanilla Minecraft follow the same discovery rules as the eight other nugget types. Testing one nugget identifies its mineral family for you. A friend tests their own sample.

1. **Look at the rock.** Combine two brass ingots and a glass pane to make a Brass Hand Lens. Use it on an exposed seam and watch the spot you touched for a few particles. The lens gives no text readout. Pairing it with a book or map won’t identify a sample or point you to a deposit. An iron pickaxe works on all 20 new ores. Bring a sample and a block of the surrounding rock back to the table.
2. **Test the sample.** Picking up, placing or examining an **Unidentified Sample** won’t reveal its name. Put it on the **left** and flint on the **right**, then choose **Test**. You keep both. To test and record in one step, start with a plain book or your Prospector’s Guide instead of flint. A plain book becomes a guide.
3. **Catch up later.** If you started with flint, leave the left slot empty, put a plain book on the right and choose **Record**. Use the same steps to update an older guide. New discoveries also update the first guide you carry. Reading another player’s guide doesn’t teach you their discoveries.
4. **Check the host rock.** Put the rock on the left and your guide on the right. Choose **Record** to mark every matching page you’ve collected. To try a single match without writing it down, put the identified sample on the left and the rock on the right, then choose **Compare**. You keep both.

**Read a ridge.** Put a quartzite block on the left and choose **Study**. Add greisen or calcite on the right and choose **Compare**. Either order works. You keep both rocks. The notes name only metals you have already identified. A pair of rocks can teach you where to look without proving what lies nearby.

You can also identify a sample by using it. Take the finished item after crafting or smithing, collect the main output yourself after smelting or blasting, or successfully fertilize a plant with apatite. Previewing a recipe, letting a hopper collect the result or taking only a byproduct won’t identify a sample.

### Reading your guide

Use the Prospector’s Guide in either hand to open the specimen case. Choose a sample from the tray to read its field notes. A green mark means you’ve matched its host rock. Switch to Pairs to see what you’ve found together. Empty slots keep undiscovered minerals hidden.

Use the arrows or scroll over the tray to change trays. Scroll over a long entry to read the rest. The keyboard controls are **Tab** to switch sections, **arrow keys** to select a specimen, **Page Up** and **Page Down** to change trays, and **Shift + Up** or **Shift + Down** to scroll the notes. Click the red ribbon or press **Esc** to close.

### Ordering a chart

On a Cheesefries planet, choose one of the 19 surveys on the right. Keep a plain compass and plain emeralds in your inventory or hotbar. A red count shows what you have against the cost. For example, **8/10** means you need two more emeralds and **0/1** means you need a plain compass. Hover over **Buy chart** for the counts. Click **Buy chart**. The search can reach a faraway deposit without loading chunks. Leave the table open until the map appears in the slot below the button. Closing while the search runs cancels the order without payment. Each chart costs one compass plus the price shown. Named items and lodestone compasses stay untouched.

| Emeralds | Minerals |
| --- | --- |
| 10 | Coal, iron, copper |
| 14 | Tin, lead, zinc, redstone, fluorite, lapis |
| 20 | Silver, gold, platinum |
| 26 | Garnet, jade, opal, emerald, diamond, ruby, sapphire |

You can order a chart before visiting the area, even without a sample. The table predicts where ore formed. If the target chunk is already loaded, it checks for remaining ore before charging you. Village prospectors still sell local maps.

The red X marks a column. New charts warn you when the estimated depth exceeds 64 blocks. **Check X** only searches 64 blocks below the current surface, so a deeper deposit can go unconfirmed.

Follow the X on the map. At a table within 64 blocks of the X horizontally, put the chart on the left, leave the right slot empty and choose **Check X**. To save the rock and depth on the chart, put your guide on the right and choose **Write notes**. You keep your guide.

In the Pocket Atlas, press **O** to cycle between symbols, pictures and hidden finds. Untested finds appear as question marks.

### Field finds

The guide has 24 field finds alongside the 19 surveyed ores. Each field find has a host you can check at the table. Only the surveyed ores have charts. **Other tested finds** records raw bauxite, peridot, raw uranium, and nuggets of bronze, chromium and gallium. These six entries have no host check or chart.

<details>
<summary>Show mineral locations, recipes and armor trims</summary>

Look for raw chromite in peridotite, manganese nodules on clay or gravel, and saltpeter on limestone or karst. Brush orange flecks in coal beds for amber. Compare recorded amber with stone or shale in the guide. Neither rock alone proves a find.

Blast pentlandite from gabbro for nickel. Put four nickel ingots around redstone dust to make a compass. Blast ilmenite from anorthosite for white dye. Try apatite from phosphorite on crops, or put scheelite from skarn between four brass ingots in a cross to make an anemometer. Nickel ingots, ilmenite, apatite and scheelite also work as armor trim.

**More minerals and their uses.** Try mica schist first. Put it in the left slot on its own and choose **Study** for a description. Look along its layers for dark flakes of graphite, rosy flecks of cobaltite or blue blades of kyanite. Keep a spare if you want to save a specimen. Each use below takes one sample.

For armor trim, put a trim template, compatible armor and the sample in a smithing table from left to right. Taking the result uses up the template and sample. Smelt cobaltite in a regular furnace. Use a crafting table for the other recipes. In each pattern, **X** is the sample, a dot is an empty space and a slash starts a new row.

| Rock | Sample | Result | How to make it |
| --- | --- | --- | --- |
| Mica schist | Cobaltite | 1 blue dye | Smelt with fuel. |
| Mica schist | Graphite | 1 black dye | Craft on its own. |
| Mica schist | Graphite | 1 empty map | `PXP / .C. / P.P` with paper (P) and a compass (C). |
| Mica schist | Kyanite | Armor trim | Use the smithing table. |
| Dolostone | Barite | 2 white dye | Craft on its own. |
| Dolostone | Celestine | 1 red firework star | Add one gunpowder in any order. |
| Dolostone | Rhodochrosite | Armor trim | Use the smithing table. |
| Dolostone | Pyrolusite | 8 black terracotta | Surround with eight plain terracotta blocks. |
| Dunite | Magnesite | 1 blast furnace | `III / IFI / CXC` with iron ingots (I), a furnace (F) and cobblestone (C). |
| Sandstone | Zircon | 2 tinted glass | `.X. / AGA / .A.` with amethyst shards (A) and glass (G). |
| Sandstone | Monazite | 8 yellow stained glass | Surround with eight clear glass blocks. |
| Granite | Molybdenite | 1 iron pickaxe | `IXI / .S. / .S.` with iron ingots (I) and sticks (S). |
| Granite | Bismuthinite | 1 cauldron | `I.I / I.I / IXI` with iron ingots (I). |
| Rhyolite | Topaz | Armor trim | Use the smithing table. |
| Granitic pegmatite | Spodumene | 4 pink glazed terracotta | `.T. / TXT / .T.` with pink terracotta (T). |
| Granitic pegmatite | Columbite | 1 smithing table | `IX / PP / PP` with an iron ingot (I) and planks (P). |
| Granitic pegmatite | Tourmaline | Armor trim | Use the smithing table. |

</details>

### Panning a river

**Tracing garnets upstream.** Hold a gold pan in your main hand and a compass in your offhand. In a flowing river, hold Use for four seconds on plain gravel beneath one or two blocks of water. Red grains or a garnet can give you the local upstream bearing. At a fork, pan each branch before choosing which way to go.

**Diamond Gravel.** Follow garnets upstream and look for flecked gravel. Brush the block or use a Gold Pan where one or two blocks of water cover it. Wade in with your head above water, aim at the gravel and hold Use for four seconds. Washing leaves ordinary gravel. If you already started brushing, the pan recovers the same find. Some washes turn up nothing.

## Field notes

- **Pocket Atlas** keeps surveyed water and ice aligned with the cursor while you pan. When a small grove borders a river, the Atlas looks for a dry spot to draw its trees. Crossing a wrapped edge preserves the painted shoreline.
- **Clouds** discard the previous world's weather when you change dimensions. The automatic Soft cloud quality check ignores loading screens and minimized windows. Sustained GPU load can still reduce detail.
- **Alpine lakebeds** follow the mountains beneath high ring lakes on new planets. Existing worlds continue to generate their original terrain.

## Exploring a planet

- **Atlas** keeps the same water marks when you pan and return to a crowded page. The server groups survey pages when the client supports it.
- **Globe** lets you grab a spinning planet where you see it. Karst searches now check the final riverbed and water level before suggesting a destination.
- **Clouds** taper the exposed edges of the rain deck in Puffy Voxel. Soft clouds track draw time at the frame it came from and check coverage again after a long flight.

### Following a river

A gold pan now follows the supply of the river at your feet through a bend. This also corrects where gilded gravel forms in new chunks.

## Clouds and maps

- When two players watch the same storm, their clouds now use the same world data for the shapes. Local wind history and viewing distance can still change the view.
- Thin cloud streaks break up more naturally. Growing rain banks suppress short, detached columns and fade in as they fill. Distant tornadoes meet the cloud base more closely.
- The Globe blends the edge of the precipitation layer across the closing meridian. The Atlas reuses unchanged survey data when you reopen it. First visits and changed areas still need a survey.

## Building a water lift

Mine plain peridotite with a pickaxe. Fill a shaft with water source blocks, then place the rock under the lowest source. Bubbles rise after about a second and carry you up. A gap or flowing water breaks the column. To stop the lift, swap the rock for stone.

## Finding chromite and making stainless gear

Look for black seams in green peridotite in newly explored cliffs and caves. Mine Massive Chromite with a stone pickaxe or better for Raw Chromite. If you’re unsure what you brought back, test the sample at the table.

Blast Raw Chromite for iron nuggets. To collect chromium too, add fluorite in the flux slot and leave space for the chromium nuggets in the byproduct slot. Craft nine into an ingot. Combine the ingot with an iron tool, weapon or piece of armor to add the Stainless upgrade. It keeps your name, enchantments and existing damage. The upgrade doubles tool and weapon durability and increases armor durability by 60%.

At a smithing table, combine a trim template, a piece of armor and a chromium ingot. Each chromium trim you wear reduces wear from hits across your armor by 5% on average, up to 20% for a full set. Small hits sometimes cost no durability. You still take the same damage.

To search for garnets, wade into the shallows near a river mouth. Keep your head above water and aim your gold pan at sand under one or two blocks of water. Hold Use for four seconds. A promising wash can yield garnet.

## Dry washes

A brief rattle and a few loose grains can warn you of an approaching flash flood in an exposed channel. Step up onto the bank. Sound and particles depend on your settings.

## Terrain compatibility

New Small and Medium planets created with Biomes can generate drowned karst towers and more varied ice fronts. Your existing terrain settings stay with your save.

## Opening the Atlas and reading the landscape

The Atlas sends explored terrain in fewer server ticks when compressed pages fit together. With controller support enabled, the client prepares the gamepad library during startup to avoid a pause when you open the book.

Look for wild rose campion near green or blue stains. Near a yellow violet, cubic pits in rusty rock suggest lead and spongy patches suggest zinc. The pan’s first advancement explains where to try red sand. A copied silver find no longer points to a false source.

The rain renderer filters out narrow columns that could form an isolated beam. Rapids are easier to locate by ear, and players on an exposed volcanic rim can hear a quiet warning before a volley. Canyon wrens can use more dry badlands ledges, and some bird burrows can now use suitable sites near chunk boundaries.

## Lake waypoints and field studies

On planets with the Glacial Flour Lakes biome, `/planet locate glacial_flour_lakes` checks the biome at the destination before recommending a bank. Worlds without that biome can still point you to a physical lake.

The first Atlas survey can share a worker with map discovery. In a thunderstorm, the narrow connection between the main cloud and its funnel holds together at a distance. This version also supplies the nest and egg support for wild ostriches in Mobs.

In Video Settings, look under Quality for **Smooth Transitions** beside the cloud controls. It softens changes in cloud cover on supported Vulkan systems. It starts off and costs extra GPU time. Your choice is remembered when the current graphics settings temporarily prevent its use.

The Atlas keeps your position when you open it on a large planet before the first survey arrives. Changing worlds clears old pages, and frozen lakes and sandbars stay clear of ripples. The globe’s weather readout and place card now follow the same block. Loading land near an unsuitable glacier skips an expensive search for ice caves.

Look beneath exposed quartzite seams. A calcite base can point to gold and a greisen base can point to tin. Follow the seam down to check. Loose sample blocks alone cannot confirm a deposit.

Switching off seasons restores ordinary bee activity. The sound of surf stops when you leave the coast for another dimension.

## Install

Use Core 0.14.147. Select a Planet preset for a new world. Back up existing generation 243 saves before testing.

Place `cheesefries-worldgen-0.15.148.jar` and its dependencies in the instance’s `mods` folder. Remove older copies and match the server’s versions for shared mods.

## Build from source

Build Core first. Place the matching dependency JARs together and run `./gradlew build -PlocalMods=/absolute/path/to/jars`. On Windows use `.\gradlew.bat build "-PlocalMods=C:\path\to\jars"` with JDK 25. The resulting JAR is in `build/libs/`.

## Compatibility

Changes to food saturation and blast furnace processing can also affect vanilla world types in the same installation.

Allow extra time for the first world load, especially for large planets. Start with Small on slower machines. This release supports bounded worlds only. The project’s separate atmosphere audit has unresolved weather and canopy checks.

## Matching versions for 26.4.1

Core 0.14.147 · World Generator 0.15.148 · Biomes 0.6.148 · Mobs 0.62.148 · Weather & Effects 0.1.148

<details>
<summary>Previous release notes and historical version requirements</summary>

## Winter terrain and snow updates in 0.14.0

The Ice Caves locator, chill effect and sounds have been removed, along with the custom icicle and hoar frost blocks, including those on cliffs and in cold caves. Surface frost keeps its original appearance. Snow updates spend less time checking clear areas and replay retained snow when a chunk first arrives. Oasis palms keep their leafy crowns without a separate frond block.

**Start a new generation 243 planet.** This set still targets Minecraft Java 26.3. It removes custom content and does not add the vanilla 26.4 biome. Keep generation 242 worlds on Core 0.12.0 and World Generator 0.13.0, with Biomes 0.4.3 and Mobs 0.56.0 if installed. Keep older worlds on their original versions. Back up saves and use matching client and server versions.

## Sand vents at springs in 0.13.0

Sand vents now have four subtly different patterns of pale sand, gravel and pinholes. The game rotates them independently to vary the appearance of springs. This changes how existing vent blocks look and leaves their placement rules alone.

**Start a new generation 242 planet.** Keep generation 241 worlds on Core 0.11.0 and World Generator 0.12.0, with Biomes 0.4.2 and Mobs 0.55.0 if installed. Keep older worlds on their original versions. Back up your worlds and install matching versions on the client and server.

## Gentler boulder steps and duckweed on beaver ponds in 0.12.0

Steep steps between adjacent columns on the same block-field boulder now rise at most two blocks. The footprint stays the same. Duckweed can also spread into flooded beaver ponds and stops spreading onto drained ground. Crowding and inhabited land protections still apply. This build also removes nine unused tornado particle definitions. The active debris effect keeps its six textures.

**Start a new generation 241 planet.** Keep generation 240 saves on Core 0.10.1 and World Generator 0.11.1, with Biomes 0.4.1 and Mobs 0.54.1 if installed. Keep older worlds on their original versions. Back up your worlds and install matching versions on the client and server.

## Multiplayer rivers and version checks in 0.11.1

- When a beaver pond covers a channel, the client stops showing a current there. Removing the pond restores the flow. Returning from another dimension or respawning also refreshes the river view.
- The server skips dry terrain when sending river updates and reuses a complete view while the player stays in the same chunk and flow conditions remain unchanged.
- Joining now checks the version of each installed Cheesefries mod, including both optional mods. Update both sides together. This release uses network protocol 4.

## Clay banks and wildlife food webs in 0.11.0

**Start a new generation 240 planet.** Keep generation 239 saves on Core 0.9.1 and World Generator 0.10.1 with Biomes 0.3.3 and Mobs 0.52.0 if installed. Keep older saves on their original versions.

Look for exposed clay along warm rivers. These banks form with either biome palette and stay in place if you play without Mobs. With Mobs installed, macaws can visit them in the morning.

The food web now accounts for reef grazing, bird foraging and predation. You can also uncover a maleo egg with a brush at an occupied nesting pit.

<details>
<summary>Earlier releases and save compatibility</summary>

## Generation 239 world loading fix

When a planet loaded a volcanic crater, terrain workers could wait on one another indefinitely. Core 0.9.1 lets workers finish sampling before they share the result. This applies to crater lakes and lava pools. Terrain generation stays at 239 and existing generation 239 saves are supported.

## Sealed cave basins in 0.10.0

You can keep playing generation 239 planets created with [Core 0.8.0](https://github.com/ryanhassell/cheesefries-core/releases/tag/v0.8.0), [World Generator 0.9.0](https://github.com/ryanhassell/cheesefries-worldgen/releases/tag/v0.9.0), [Biomes 0.3.1](https://github.com/ryanhassell/cheesefries-biomes/releases/tag/v0.3.1) and [Mobs 0.22.1](https://github.com/ryanhassell/cheesefries-mobs/releases/tag/v0.22.1). Back up the world and update the installed mods together. Keep generation 238 and earlier saves on their original versions.

After prolonged upstream rain, a sealed cave basin can fill with real water. The water can carry or drown a player. The flood drains as runoff subsides. Replacing a flood block gives up the mod's claim to that spot, including across a save and reload.

The default flash-flood setting is on. Operators can use `/planet hydrology set rwgFlashFloods false` to turn off flood push and drowning hazards and drain loaded basin water. For basin placement alone use the server or single-player JVM argument `-Drwg.flood.backwater=false` and restart. `-Drwg.flood.cave=false` disables the cave current too. Revisit flooded chunks with this version installed so deferred cleanup can finish before removing the mod.

Full layers are rare. In four world surveys covering 100 game days each, none of 15 sealed basins filled a layer. The largest rise reached 27.45% of the first layer. A controlled storm in a generated cave verified filling, recession and preservation of edits. Shallow cave currents and dry wash hazards can still appear without a full layer.

## Underground currents in 0.9.0

You can keep playing generation 239 planets created with [Core 0.7.0](https://github.com/ryanhassell/cheesefries-core/releases/tag/v0.7.0), [World Generator 0.8.0](https://github.com/ryanhassell/cheesefries-worldgen/releases/tag/v0.8.0), [Biomes 0.3.0](https://github.com/ryanhassell/cheesefries-biomes/releases/tag/v0.3.0) and [Mobs 0.22.0](https://github.com/ryanhassell/cheesefries-mobs/releases/tag/v0.22.0). Back up the world and update the installed mods together. Keep generation 238 and earlier saves on their original versions.

Rain upstream can raise a cave river even when the sky above you is clear. Listen for a swell before delayed runoff arrives. Spray marks the current. In shallow water, the push follows the passage toward its outlet and puts out fire.

The current leaves blocks and player builds in place. It adds no drowning damage. The flash-flood setting controls the push. To disable this cave feature entirely, add the JVM argument `-Drwg.flood.cave=false` to the server or single-player launch settings and restart.

## Volcanic terrain in 0.8.0

Generation 239 introduced a terrain change. To keep playing a generation 238 planet, keep its original mods in a separate installation. The last generation 238 releases were [Core 0.6.0](https://github.com/ryanhassell/cheesefries-core/releases/tag/v0.6.0), [World Generator 0.7.0](https://github.com/ryanhassell/cheesefries-worldgen/releases/tag/v0.7.0), [Biomes 0.2.13](https://github.com/ryanhassell/cheesefries-biomes/releases/tag/v0.2.13) and [Mobs 0.21.3](https://github.com/ryanhassell/cheesefries-mobs/releases/tag/v0.21.3). Use the same optional mods that were installed when you created the planet.

Volcanoes now form clusters and leave longer gaps along ridgelines. On the lower slopes, snow builds from one to seven layers over the original rock. Those layers follow the seasons. Higher up, snow settles in larger patches on the ice. Steam vents keep a clear ring around them.

Compare the synthetic views of the [snowline](https://github.com/ryanhassell/cheesefries-worldgen/blob/v0.8.0/art/0.8.0/snowline.png) and [volcanic chains](https://github.com/ryanhassell/cheesefries-worldgen/blob/v0.8.0/art/0.8.0/arcs.png).

## Storm sounds in 0.7.0

Listen for which way the funnel is moving. The roar comes from its direction, with a softer landspout and a higher waterspout. Close to a land funnel, you can hear wood and gravel break. Hurricane wind builds into a howl above 25 m/s and dies down as the local wind falls.

Both sounds use the Weather volume slider. They fade to half volume under cover and to silence underground or underwater. Overlapping funnels share one voice to keep the volume in check.

This update keeps Core 0.6.0, weather protocol 3 and generation 238. Back up your world before updating.

## Landspouts in 0.6.0

Watch for a narrow, twisting funnel underneath low thunderstorms. Landspouts can lift loose items and small animals. Players stay on the ground. Approaching landspouts have their own warning and appear by name in the weather readout.

This release uses weather protocol 3. Update Core and World Generator together on clients and servers. Back up your world before updating. Older builds cannot read a saved storm containing a landspout.

[Compare a landspout and a regular tornado in a synthetic scene](https://github.com/ryanhassell/cheesefries-worldgen/blob/v0.6.0/art/0.6.0/landspout.png)

## Weather compatibility in 0.5.1

This build uses Core 0.5.0 for a gradual start to rainfall under growing storm clouds. Existing generation 238 planets can continue. Terrain generation and weather networking are unchanged.

## Storms on the horizon in 0.5.0

Storms could vanish and reappear in a crowded sky as the nearest 64 changed. The new weather channel carries up to 128 storms and remembers each player's selection while storms stay in range. In a ten-minute simulation with up to 104 storms in range, the old channel dropped 18 visible storms. The new channel dropped zero.

The cloud renderer no longer loads an unused hook into Minecraft’s private texture data.

Use matching versions on the client and server. Earlier versions use a different channel and will miss weather updates.

## Weather compatibility in 0.4.2

This build uses Core 0.3.0 for the low-cloud correction. Rising air now affects how much cloud cover reduces daytime heating. Weather on existing planets can change. World generation, the cloud renderer and audio are unchanged from 0.4.1.

## Ground shadows and cloud transitions in 0.4.1

Cloud shadows now appear on nearby terrain during daylight. Puffy Voxel keeps shallow cloud banks visible, and the two mesh styles use a finer pattern when clouds fade in or change shape. Some grain remains visible during the fade.

This update keeps the weather simulation, terrain generation and sound levels unchanged.

## Fog beneath low clouds in 0.4.0

Visibility now falls gradually as you approach a dark, low cloud bank. Fog follows the height and colour of the rendered underside, including deep rain clouds. The Fog Density slider controls the effect.

This applies to the two mesh cloud styles. Vanilla Evolved also adds subtle shading that moves with the clouds. Terrain generation and audio are unchanged.

## Local rain and snow at each block in 0.3.3

A warm storm crossing a desert or snowy plain now registers as rain in client block checks. Those checks follow the simulated weather in that chunk, using the same rain and snow thresholds as the server. Glass roofs still keep the blocks below them dry. Light drizzle can appear before blocks count as wet.

Storm frequency, sound levels and terrain generation are unchanged.

## Sunbeams through broken clouds in 0.3.2

Thin cloud can now let sunlight through gaps between thicker banks. Look for shafts of light under a partly cloudy sky in the morning or late afternoon. Storm clouds still block them. Ground shadows, world generation and sound levels stay the same.

## Sound registry cleanup in 0.3.1

This patch removes the unused sound and subtitle for an old dung beetle contest. Beetles still roll their own balls and rasp. The storm, volcano and penguin recordings are unchanged. New build checks cover the full sound registry, subtitles and the range of quiet wildlife effects.

## Storms and volcanic unrest in 0.3.0

Blizzards have a high whistle over rushing air. Sandstorms have a lower roar with sharp, scattered gusts. Hail sounds different on stone, wood, leaves, snow, soft ground and water. A direct hit sounds different when you wear a helmet. Listen for a low rumble near a restless volcano.

[Download the offline listening page](https://github.com/ryanhassell/cheesefries-worldgen/releases/download/v0.3.0/Cheesefries-weather-0.3.0.html) and open it in a browser with Ogg Vorbis support to compare all 35 clips. Existing storm timing, volcanic activity and terrain rules are unchanged.

World Generator also supplies the new Adélie and emperor penguin sounds for [Mobs 0.14.0](https://github.com/ryanhassell/cheesefries-mobs/releases/tag/v0.14.0). Install Mobs to see and hear the penguins.

## Planet loading in 0.2.2

This build uses Core 0.2.1 so that a slow oasis calculation no longer blocks other ponds during terrain preparation. Planet sizes, terrain rules and the food web are unchanged.

## Savanna food web in 0.2.1

World Generator supplies the food web shared with Mobs. Lions can take wildebeest, ostriches and giraffe calves. Adult giraffes are too large. Add Mobs to see lion prides. World Generator still works with Core alone.

## Snow and chunk loading in 0.1.4

Snow updates prioritize areas waiting to appear on screen. Empty, dry periods can advance together. Existing snow still advances one weather step at a time. Chunks waiting for snow data have a bounded retry period.

This patch keeps the terrain generator and biome selection unchanged.

</details>

</details>

Released under the [MIT license](LICENSE).
