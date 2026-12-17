---
navigation:
  title: Useful production
  icon: rematter:chemical_processor
  parent: index.md
  position: 3
---
# Build for something you need

Glass teaches storage and recipe selection. A furnace already makes glass cheaply. Use ReMatter's next steps to recover useful materials, handle byproducts and choose between competing products.

## Silicon for your storage network

ReMatter adds no silicon item. This route needs a supported mod such as AE2, Refined Storage, Oritech or Energized Power.

1. Decompose one sand into **1,000 silica units**. Keep the Cell in the connected Matter Drive.
2. Run **Silica electrolysis** in the Chemical Processor. It uses ordinary silica and produces **1,000 silicon and 1,000 oxygen units**. Leave space for both products.
3. Select the installed mod's silicon item in the Synthesizer. Each item takes **250 silicon units**, so one sand yields **four items**.

The complete route costs **136,000 base FE**. Decomposition uses 8,000 FE, electrolysis uses 64,000 FE and the four synthesis batches use 16,000 FE each. If you already have silica in storage, start at step 2.

Refined Storage can also smelt quartz directly, and Mekanism can crush sand into silicon. The chemical route provides oxygen and shares material stock with other machines. Check the Chemical Processor recipe before investing in the equipment.

<OptionalSection modId="mekanism">

Keep the oxygen for Mekanism's **Purification Chamber**. Connect a Pressurized Tube to a compatible face on the Matter Drive for a **1:1** oxygen transfer ratio. New Drives allow transfers by default. Use **Settings → Access → Pipes & hoppers** to check an existing Drive.

</OptionalSection>

If you have no oxygen consumer, select **Vent oxygen: On** under the Chemical Processor's **Production settings** and confirm. Only newly produced oxygen is discarded. Previously stored oxygen stays in its Cell. Venting begins off; network crafting always retains its contracted byproducts.

## Bronze from available metal

Supported bronze items use the conservative common composition from their interchangeable recipes: **3,000 copper + 125 tin units make four bronze ingots**. Recover tin from supported tin materials and copper from ordinary copper. Choose an installed mod's bronze output in the Synthesizer. Check the exact batch rather than assuming a universal one-ingot quantity.

## Steel from soil and iron

Decompose dirt, then run **Soil separation** in a Chemical Processor. A batch yields carbon, silica and water. Use **1,000 iron + 10 carbon units** per supported steel ingot in the Synthesizer. This gives soil a useful role while the silica can make glass and the water can be exported as fluid.

Byproducts need storage room. An incomplete result never consumes part of the batch. Water remains a stored liquid until the Synthesizer exports it; the Chemical Processor itself has no water output pipe.

## Lava without a Nether trip

Use the complete chain:

**Cobblestone → Decomposer → Mineral blending in Chemical Processor → Mineral melting in Chemical Processor → Lava in Synthesizer.**

One full route to **1,000 mB** costs **192,000 base FE**: 8,000 + 32,000 + 128,000 + 24,000. Supply the final Synthesizer, select Lava, and collect it from its tank or extract it with a fluid pipe. The Chemical Processor creates stored liquid; it does not skip the final export cost. This is a material supply route, not a power generator.

## Keep a reserve

Select a recipe and open **Settings → Production**. Set a target divisible by its yield. Zero disables target-driven production. A process counts its selected substance and phase across the connected ReMatter network; a physical producer counts only its own item or fluid output buffer.

The target is a hard ceiling. A 1,000-unit batch will not fit under a target of 1,500 after the first batch. Several producers share planned outputs and inputs, so they cannot each promise the same stock. Manual requests and native crafting jobs have priority. AE2, RS, chests and external tanks are outside this stock count.
