ROAM (Radio over Adhoc Mesh)

ROAM is a user friendly off-grid communication infrastructure geared towards cheap and reliable communication and location sharing.

End Goal

ROAM's end goal is an infrastructure where anyone inside a designated off-grid area can communicate and have their location known, either by approved users inside the mesh, or by outside parties through an MQTT bridge.

Overview

ROAM is a self-directed project exploring LoRa mesh networking, built on the Meshtastic platform, as a communication layer that works without cellular service or internet access. Messages and GPS location data relay node to node across the mesh, so the network keeps working even when traditional infrastructure is down or was never there in the first place. An MQTT integration lets mesh activity be shared outward to approved external systems, so location and status can be visible outside the mesh itself when needed, not just to nodes carried by mesh members.

Current Status
App layer working: encrypted messaging and location tracking, running on Meshtastic
Next hardware prototype: 3D model complete, physical build not yet started
Hardware

Current:

Heltec WiFi LoRa 32 V3
1000 mAh battery
<img width="481" height="667" alt="image" src="https://github.com/user-attachments/assets/082b9bf6-cb9b-45e9-b6cd-4c48c83e23aa" />

Next prototype (3D model complete, build pending):

Seeed Xiao nRF52840
Seeed Wio-SX1262
600 mAh battery
<img width="200" height="257" alt="image" src="https://github.com/user-attachments/assets/17141b37-b9f2-4618-a997-19cb2a1d3d2e" />


The move to the Xiao nRF52840 and Wio-SX1262 is aimed at a smaller footprint and lower power draw while keeping cost per node low.

Software / Firmware

ROAM runs stock Meshtastic firmware and the custom app, no custom firmware or forks yet.
<img width="420" height="911" alt="image" src="https://github.com/user-attachments/assets/07b419c7-1732-4d37-94ed-be3e4d502a8a" />
<img width="420" height="911" alt="image" src="https://github.com/user-attachments/assets/08d47409-cb5d-46a5-b09f-f4df79aa9b6a" />


Key Features
Low cost: built on affordable, off-the-shelf LoRa hardware, no proprietary radios or subscription fees
Encrypted by default: AES256 encryption on all mesh traffic
Multi-hop routing: messages and location data relay node to node without a central server or internet uplink
Location sharing: GPS position shared across the mesh for approved users, with an MQTT bridge for sharing status outside the mesh
User friendly: usable without a networking or RF background
Field Testing
Achieved an approximately 80 mile connection using two hops, tested from an elevated location, showing the practical range of the mesh goes well beyond a single node's line of sight.
[Add more test results here as they come in: date, distance, hop count, terrain/conditions]
Architecture


Setup
Flash stock Meshtastic firmware to the board using the Meshtastic web flasher or CLI.
Configure the mesh channel name and set an AES256 encryption key.
Pair the node with the Meshtastic app over Bluetooth.


Lessons Learned

The current hardware setup worked to get familiar with Meshtastic and prototyping the app, but its biggest flaw was its 6-8 hour battery life due to the computationally expensive esp32 chip.  
Future Work
Build and test the Xiao nRF52840 + Wio-SX1262 prototype with the 600 mAh battery
Design 2 new types of nodes:
1. The Backbone node- This solar-powered node should act as the mesh backbone that receives and forwards packets from users in an area.
2. The Bridge node- This internet-connected node acts as the bridge between the LoRa mesh and the internet, allowing communication around the world.

Once the hardware is figured out for these other nodes, proper software and firmware infrastructure design is necessary to fully bring the system together in a comprehensive and user-friendly manner.
The ideal infrastructure is that you have personal tiny nodes that only send and receive packets, with no forwarding of other users' packets to save battery life.; GPS and UI is offloaded to users SmartPhone. Packets are then sent to the backbone nodes, ideally placed at the highest points of an area. The backbone nodes flood the mesh, sending to other backbone nodes until the packet reaches a Bridge node, which takes the User ID to identify it, sends it to a server that then sends a twilio ran sms message to the intended receiver with something like "Jackson Gray has a message for you: 'Hey, I am heading back to the base camp now'. To view location and respond, download this app or click this link for a browser viewer" 
