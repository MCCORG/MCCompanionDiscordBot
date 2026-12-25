type: text
hidden: true
issues: InitialConnection-32 || Kelp for more info
aliases: kelpcode
title: "Kelp" error code
color: failure

---
InitialConnection: `32`
ClientReason: `Timeout`
ProtocolConstant: `TIMEOUT`

This error appears when the Bedrock client timed out when trying to connect to the server, which could occur due to a variety of reasons.
First, check that the server address and port are correct (the default port is 19132), that the server is online, and that it accepts Bedrock players.
Then try a different server. If that one works, the problem is with the original server.

For more help, please see [our guide](https://mccompanion.net/docs/issues/mcf-issue).