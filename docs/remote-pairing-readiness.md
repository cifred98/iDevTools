# RemotePairing readiness

This experimental branch adds connection-stage diagnostics and retains the existing, device-approved USB and legacy wireless paths. It does **not** make a previously unavailable iOS service reachable over a VPN. The modern transport is deliberately unavailable in this build. A trusted VPN is useful network protection, but it does not by itself establish the identity of the iPhone or establish that iOS exposes the relevant listener to that VPN.

## Capability matrix

| Transport | Basic device utilities | Developer services | Requirements and current status |
| --- | --- | --- | --- |
| USB trusted Lockdown | Existing behavior | Existing CoreDevice/RSD path | USB authorization and iPhone Trust; developer tools additionally depend on the OS, Developer Mode and available services. |
| Legacy trusted wireless | Existing behavior when iOS permits access | Existing CoreDevice/RSD path when available | Previously approved pairing and permitted network; discovery, initial TCP, negotiated service connection and heartbeat are separate conditions. |
| Modern direct RemotePairing | Not implemented | Not implemented | Independent, explicit device-approved enrollment, mutually authenticated peer identity, an iOS-exposed endpoint, and actual RSD capability discovery are required. No automatic fallback or assertion of parity with the legacy path. |

## Secure enrollment prerequisite

The project currently locks `idevice` 0.1.68. Its latest released successor 0.1.69 and upstream revision [d4249390](https://github.com/jkcoxson/idevice/tree/d424939089e6d9e7a3df61005c5b861d6ba9f469/idevice/src/remote_pairing) were reviewed. Those APIs do not expose enough validated, durable device identity for this application to independently establish mutual peer authentication. A successful host-side pairing alone is not sufficient. A manually entered IP address or membership in a VPN is not a trusted device identity.

A future integration needs an upstream-supported, reviewed solution that:

- enrolls an iPhone only after an explicit user action and the device's ordinary approval flow, on a supported transport;
- authenticates the device's enrolled identity and uses a durable, encrypted, device-specific peer record, separate from the existing classic pairing record;
- authenticates the same peer for every new connection before exposing tools, rejects changed or unverified identities, and does not silently re-enroll or fall back;
- uses only the endpoint and services actually exposed by the authenticated device; treats an inaccessible listener or an unavailable service as a reported limitation, not a reason to bypass it;
- validates service availability individually after connecting, rather than assuming a modern developer tunnel exposes all classic Lockdown utilities;
- clears session-only state on cancellation or loss without exposing pairing records, cryptographic keys or protocol payloads in diagnostics.

Before enabling the modern transport, tests must demonstrate that unapproved enrollment, a different device, malformed authentication material and interrupted sessions fail closed. Verify the supported enrollment and service paths with an explicitly approved physical test iPhone, including any VPN route that the device itself permits. A successful Android build or a reachable VPN address alone cannot establish this interoperability.

An independent implementation's [protocol and security contract](https://github.com/JaviSoto/device-hub-ios/blob/main/Docs/ProtocolSecurity.md) offers useful design context for mutual peer authentication; it is not an implemented or validated dependency of iDevTools.
