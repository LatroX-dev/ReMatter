---
navigation:
  title: Quantum Energy
  icon: rematter:quantum_energy_controller
  parent: index.md
  position: 22
item_ids:
  - rematter:quantum_energy_controller
  - rematter:quantum_energy_connector
---
# Send power wirelessly

Two **Quantum Energy Connectors** can power a machine in another dimension. Keep both connectors and their attached devices loaded. A network never loads chunks on its own.

<RecipeFor id="rematter:quantum_energy_connector" />

## Connect a generator to a machine

1. Mount a connector directly on the generator's FE output face. Open **Network** and create a network. Give it a name and a color. Choose **Input** under **Transfer** to feed power into the network.
2. Mount another connector on the machine's FE input face. Join the same network and choose **Output** to deliver power to the machine.
3. If a device is idle, check its port direction and the connector's Redstone setting.

Each connector has four inlays that show its network's color. Choose one of eight presets or use the RGB sliders and hex field for a custom color. The inlays stay colored when Redstone pauses power. They turn gray if access is lost or the network is removed. The arrows always show the transfer mode.

## Manage networks

<RecipeFor id="rematter:quantum_energy_controller" />

Open any **Quantum Energy Controller** you can access. Select the network name to browse your networks and networks shared with you. You can own up to 32. The list shows eight per page. Each network has separate permissions, connections and a 2,000,000 FE buffer. Changing views leaves everyone else's view and all power routes unchanged.

The controller has no cable ports. You can move it, unload it or remove it while the network continues to supply machines.

**Overview** shows the connected device's custom name, or its block type when unnamed. Give the connector a separate label under **Settings** → **General** to show its location below the device name. Hover over the row for details. Names are only visible to players with access.

Open **Network** to change a network you own. Renaming or recoloring it keeps its connections. To remove it, empty its buffer, disconnect its loaded connectors and turn off charging on loaded controllers using it. Any unloaded connectors left on a removed network will need to be linked again.

## Configure a connector from the controller

In **Overview**, click a device row you manage. Edit its connector label, transfer mode, FE/t limit, priority and Redstone response. To move it to another accessible network, choose the new network in the editor. Select **Save changes** to apply the changes.

The controller and connector must both be loaded. You need management rights for both, even on a public network. If the connector changes while you edit it, reopen its row to see the latest settings.

## Find devices and change several connectors

Select the magnifying glass in **Overview** to open **Devices**. Search by machine name, connector label or block ID. Use the filters to narrow the results by transfer mode and connection status. Right-click the search box to clear it.

**Offline** shows your last known connections in unloaded chunks on networks you manage. Hover over a row to see its location. On existing worlds, load each connector at least once to register it. The list never keeps a chunk loaded. An offline connector cannot be selected or edited.

- Select connectors across pages or use the check mark to select a page. You can edit up to 64 at once. Changing the search or filters clears the selection.
- Select **Edit**, check only the fields you want to change, then save. For example, give all pumps a higher priority and leave their transfer limits alone.
- To reuse settings, select one connector and press **Copy**. Select the destinations, press **Paste**, review the mode, limit, priority and Redstone response, then save. You can switch networks on the same controller while its menu stays open. Names, network assignments and access rules stay with each destination.

If a selected connector has changed or unloaded, check the list again and reselect the destinations.

## Read the graphs

**Statistics** shows up to one minute of activity for the selected network. Each point covers 20 game ticks. The three plots use the same scale for incoming energy, power supplied to machines and wireless charging. Hover over the graph to compare the same second across all three. Hover over a row label for its average, peak and total.

The balance subtracts machine use and charging from incoming energy. A negative balance means storage is covering a shortfall. History covers active ticks and starts fresh when the world reopens.

## Balance supply and demand

Choose **Bidirectional** for storage such as an [Energy Cube](energy.md) with its attached face set to **Input/Output**. Storage supplies a shortfall or absorbs surplus power. The green up arrow and red down arrow identify this mode.

**Unlimited** is the default. The attached device and its port still limit the transfer rate. Choose **Custom** to cap a connector at 1 to 2,147,483,647 FE/t. Give critical machines a higher **Priority** so they receive power first when supply runs low.

## Share access and charge gear

The controller's **Network** tab sets who can connect. Choose **Private** for your own use, **Trusted** to include trusted players or **Public** to share with everyone. Each device has separate access controls in **Settings**.

**Wireless Charging** shows the network you selected on the controller. A lightning bolt marks the current power source in the network list. If you select another network, choose **Use for charging** to switch all enabled groups to it. Browsing alone keeps your gear on the current source.

Wireless charging starts **off** for all gear. Keep the controller loaded. Redstone on the controller affects charging only. When viewing the charging source, enable **Main hand**, **Offhand**, **Hotbar**, **Inventory**, **Armor** or **Accessories** separately. Main hand follows the selected slot. Hotbar covers the other eight slots. Inventory covers the remaining storage slots. Only the controller owner's gear receives power. Accessories require compatible Curios slots.

For a bridge that also carries substances, see [Entangled Links](links.md).
