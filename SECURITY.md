# Security policy

## Supported versions

Only the latest release gets fixes. Update before reporting.

## Reporting a vulnerability

Please don't open a public issue. Use **Report a vulnerability** on the [Security tab](https://github.com/P6g9YHK6/Miroir/security/advisories/new) instead, so it stays private until a fix is out.

Include the Miroir version, Android version, and steps to reproduce. I'll reply within a few days.

## Scope

Things that matter most:

- The built-in HTTP/HTTPS server and anything it serves
- PIN and Basic Auth (bypasses, brute force, leaking credentials)
- Imported certificates and their storage
- Anything that exposes the screen or audio to someone who shouldn't see it
- Remote control: anything that lets someone touch or type on the phone without the rights set in the app, or lets another website do it through a viewer's browser

Out of scope: the browser warning on the built-in self-signed certificate (expected, see the README), typing that can be read on the network when control is used over plain HTTP (the app and the page both warn about it), and attacks that need root or physical access to an unlocked phone.
