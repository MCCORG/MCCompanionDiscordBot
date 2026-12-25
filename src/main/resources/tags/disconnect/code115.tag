type: text
hidden: true
issues: InitialConnection-115
title: "Door" error code
color: failure

---
InitialConnection: `115`
ClientReason: `NetherNetClientSignalingError`
ProtocolConstant: `CONN_CLIENT_SIGNALING_ERROR`

With the Bedrock 26.70 update, consoles can no longer connect to HTTP signaling servers.

This has to be fixed on the server you are joining, not in MCCompanion. Please contact the server's owner or try a different server.

If you own the server, set up HTTPS for signaling (or ask your hosting provider how), then check it with our [NetherNet test](https://mccompanion.net/nethernet-test).
