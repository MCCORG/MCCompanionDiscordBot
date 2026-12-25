type: text
hidden: true
issues: InitialConnection-83
title: "Door" error code
color: failure

---
InitialConnection: `83`
ClientReason: `NetherNetICE`
ProtocolConstant: `CONN_ICE`

This error usually occurs when a firewall, VPN or NAT setup blocks the connection. Turn off any VPN, avoid guest networks, then try a different server.

If only one server gives this error, the problem is most likely on that server's side. Its owner can check it with our [NetherNet test](https://mccompanion.net/nethernet-test).
