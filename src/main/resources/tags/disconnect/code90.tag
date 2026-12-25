type: text
hidden: true
issues: InitialConnection-90
title: "Block" error code
color: failure

---
InitialConnection: `90`
ClientReason: `BadPacket`
ProtocolConstant: `BAD_PACKET`

This error appears when the Bedrock client receives an invalid packet. Please make sure MCCompanion and Minecraft are up to date, then try a different server. If it happens on every server, open the Console in the MCCompanion app, turn on debug (the bug icon), try joining again, then press Copy logs and paste them here.
Additional information: This issue occurs when the server sends a malformed or invalid packet.