---
navigation:
  title: Your first glass
  icon: minecraft:glass
  parent: index.md
  position: 2
item_ids:
  - rematter:decomposer
  - rematter:material_synthesizer
---
# Sand, a Cell, then glass

Use your [starter line](setup.md), its **4M Matter Cell in the Drive**, a fueled Crystal Generator and **one sand**.

## 1. Load the Decomposer

Open the Decomposer. Put sand in its material input. The adjacent Drive supplies storage through the Cell installed there.

Check the storage source in **Settings**, then return to **Machine**. If the Decomposer is paused, press **Start**.

Wait for the cutter to finish. The sand is consumed only when its full result can be stored. Open the Drive's **Contents** tab: it now contains **Silica**.

## 2. Keep the Cell in the Drive

Leave the Cell installed. The touching Synthesizer can use the same silica without moving an item or Cell between machines.

Open the Synthesizer's **Settings** tab to check its connected storage, then return to **Machine**. If the Cell or network changes during a batch, the machine restarts that batch by itself once the storage is valid again. Nothing is consumed before a batch completes.

## 3. Choose and make glass

1. Press **Choose recipe**, or the current recipe name if another product is selected.
2. Search for **Glass**, then select its icon.
3. Inspect the required ingredients and output.
4. Press **Use recipe**.
5. Press **Make 1** to request one complete batch.

For more glass, click the number beside **Make**, type the batch count and press **Enter**. Hover over the field to see the total output. An empty field means one batch. The field resets to one after each request.

Use **Add** to queue up to 4,096 batches in total. If you paused an order, press **Resume** to continue it.

For example, queue **128** glass and set an Item Pipe to extract from the Synthesizer into a chest. The output slot holds one normal stack. When it fills, production waits until you or the pipe make space, then continues automatically.

Take **one glass** from the output when the press finishes. Leave **Loop** off for this experiment. Switching **Loop** on requests continuous production. Hover the recipe and action symbols to see their full labels.

**The same sand-derived silica has become a useful building material.** The Cell remains usable; the Crystal is not spent. It is not a free-copy recipe, and does not multiply the amount of material.

## What the numbers mean

With default recipes and no upgrades, one sand produces **1,000 solid silica units** using **8,000 FE** over **200 ticks** (**40 FE/t**). One glass consumes those **1,000 units**, plus **16,000 FE** over **200 ticks** (**80 FE/t**). With empty machine buffers, **11 plain crystals** cover decomposition and **21 more** cover synthesis. Direct the generator to the current processor so it receives its share.

The Cell stores these quantities without separate silica inventory items. One batch of nuggets or fluid can have a different item count or volume; **Make 1 requests the displayed complete batch**.

Server recipes can differ. Always use the machine's displayed requirements.

## Try another material later

The product list contains only approved outputs. Stored ingredients can be used for another listed recipe when its exact requirements are met. Knowing that recipe does not add missing stock.

For continuing production with hoppers or a larger network, see [Drive and automation](automation.md). If the first batch waits, check [the machine's status](help.md).
