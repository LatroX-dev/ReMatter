---
navigation:
  title: Cable and controller budgets
  icon: rematter:resonant_matter_cable
  parent: index.md
  position: 18
item_ids:
  - rematter:matter_cable
  - rematter:reinforced_matter_cable
  - rematter:resonant_matter_cable
  - rematter:primal_matter_cable
---
# One controller, one budget

| Cable tier | Ordinary matter work | Native FE input |
| --- | --- | --- |
| Standard | 128 u/t | 4,096 FE/t |
| Reinforced | 1,024 u/t | 65,536 FE/t |
| Resonant | 8,192 u/t | 4,194,304 FE/t |
| Primal | 65,536 u/t | 16,777,216 FE/t |

The **best usable route**, including its weakest cable, determines the tier. Direct contact is Standard. Equal cables and extra ports do not add their rates. A better path can replace a bottleneck without changing yield, Field, Precision or efficiency.

All active manual and native crafting jobs share the controller's matter budget. 1,000 u in plus 1,000 u out owes **2,000 u transfer work**. Progress pays this work; the complete material change still commits atomically. Waiting or failed batches do not leak matter.

No idle transfer credit is saved for future batches. Route changes affect the remaining work of the same job. The controller shows the effective rate and cable-limited status.

Native FE input shares one best-route budget across ports. External cables remain supported with a shared absolute controller cap of **524,288 FE/t** on standard machines (**1,048,576 FE/t** on the Transmutation Reactor and **4,194,304 FE/t** on the Primal Reactor). Native and foreign input together stay below that total; neither receives a new allowance per side.

Foreign owners' networks remain separate. [Entangled Links](links.md) provide one short Standard connection, not chunk loading or free bandwidth.
