# ReMatter code map

The [Java packages](../src/main/java/dev/latrox/rematter) separate the chemistry model, server machinery, optional mod integrations, networking and client presentation. The [data pack guide](data-packs.md) describes the profiles and policies consumed by this code.

## Following a production request

1. The chemistry registry loads profiles, process definitions and synthesis permissions. A decomposition profile alone never grants synthesis permission.
2. `SynthesisRoutePlanner` is the route finder entry point. In `content.planning`, `AcquisitionPlanner` compares alternatives using inventory, decomposition and machine routes. `ProductionIndex` caches registry lookups. Each request still supplies its own stock and unlocks.
3. `RouteJobHandler` handles server requests. `RouteJobValidation` checks the request, feed selection and capacity helpers plan the inputs, and `RouteJobCommit` handles the final operation. `SubstanceRouteJob` handles substance targets.
4. `MachineBlockEntity` coordinates the installed machine. `MachineInstallation` tracks ownership, placement and chunk tickets. `MachineStructureLink` coordinates ports and multiblock parts. `MachineExtensions` connects specialised devices to their energy, fuel and reactor controllers.
5. `MachineOrderControl` keeps the order and its actor together. On each server tick, `MachineExecution` selects the processor and `MachineProcessingRules` checks requirements and costs. `MachineBatchProcessor` advances batches and `MachineWorkPersistence` handles saved work.
6. `MachineInventory` manages slots and mounted cells. `MachineNetworkTransfers` finds the network, reserves resources and returns held materials when needed.

## Storage, transport and monitoring

| Entry point | Where to follow the work |
| --- | --- |
| `MachineMatterNetwork` | `MatterNetworkScan` discovers loaded nodes. `MatterRelayPolicy` handles relay restrictions. `MatterStorageTransfers` and `MatterTransferBudget` handle movements and limits. |
| `ChemicalTankBlockEntity` | `TankContents` journals the active storage medium. `TankStorageData`, `TankFluidCodec` and `TankNbtLimits` validate saved data. `TankHandTransfer` and `TankContainerSlots` handle transfers. `TankCardApplication` checks settings before applying them. |
| `FluidPumpBlockEntity` | `PumpPoolScan` searches loaded chunks in bounded steps. `PumpDrainCycle` rechecks the intake, runs permission and event checks and coordinates world changes with the energy and fluid transaction. |
| `StorageBinBlockEntity` | `StorageBinPlayerTransfers` handles click timing and transfers. `StorageBinItemData` validates portable bins before placement or an upgrade. |
| `MatterCablePower` | `CablePowerAccess` checks ownership and connections. `CablePowerGraph` represents the loaded network. `CablePowerRoutes` selects paths by throughput, then hop count. |
| `PipeNetwork` | `PipeRouting` finds candidates. `PipeDistribution` orders them. `ResourcePipeTransfers` shares item and fluid transactions, with separate endpoint rules for each medium. `GasPipeTransfers` uses substance journals. `PipeMeasurements` performs read-only traversal. |
| `MatterMonitorBlockEntity` | `MonitorTargetAccess` checks targets. `MonitorTelemetry` tracks readings, history and alarms. `MonitorPanelSettings` and `MonitorPanelCodec` manage display choices and remote bindings. `MonitorWallMembers` updates loaded wall members. |
| `MatterMonitorBlock` | `MonitorRedstonePropagation` traces alarm updates across neighbouring blocks in loaded chunks. |
| `ConfigurationCardData` and `ConfigurationCardInteractions` | `ConfigurationCardReader` validates saved fields. `DeviceCardInteractions`, `MonitorCardInteractions` and `LinkCardInteractions` handle the respective targets. |

A machine can reject an operation when live conditions change between planning and execution. An incomplete network reading must remain distinguishable from an empty network. `BlockEntityRawData` keeps a detached copy of unsupported data for lossless saves. `StoredItemStacks` checks explicit counts before the item codec can replace invalid amounts with one.

Pass the transaction context directly to nested operations. Slot predicates called by other mods can run inside an open transfer without receiving its context. Only these callbacks use `TransferState.containerCallbackParent()` to retrieve the parent through NeoForge's legacy accessor. This lets a simulated energy transfer roll back without committing the caller's transaction.

## Menus, construction and rendering

- `MachineMenu` delegates terminal requests to `TerminalMenuActions` on the server. `MachinePlacementPreview` predicts slot placement from synchronised data. The server checks its own inventory before accepting a move.
- `IndustrialBlueprint` uses `BlueprintLayout` to reconcile an existing chamber with the requested layout and `BlueprintSymmetry` to group possible placements.
- `MachineScreen` uses `MachineReadout`, `MachineBlueprintPanel` and `MachineUpgradesPanel`. `SynthesisRouteScreen` separates target selection in `RouteTargets` from the explanation in `RouteDetails`. `MatterMonitorScreen` delegates its preview to `MonitorPreview`.
- `ItemDetails` supplies item descriptions through the NeoForge tooltip event. `FixedMaterialModel` provides material and particle information for dynamic block models with fixed materials.

## Verification

Run `./gradlew build runGameTestServer checkAssets` with Java 25. On Windows use `gradlew.bat`. Java compilation includes deprecation checks and treats warnings as errors. The [unit tests](../src/test/java/dev/latrox/rematter) cover deterministic calculations and state transitions. [Server GameTests](../src/gameTest/java/dev/latrox/rematter) exercise real block entities, inventories, chunk boundaries and transaction callbacks. Optional mod and pack behaviour needs a separate integration run with the relevant mods installed.
