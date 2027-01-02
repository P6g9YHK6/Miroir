# Third-party libraries

Shipped inside the app, each under its own licence. The full texts are in [app/src/main/assets/licenses](app/src/main/assets/licenses), and in the app under Settings, About:

| Library | Licence |
|---|---|
| AndroidX, Material Components | Apache-2.0 |
| ZXing core | Apache-2.0 |
| libadb-android | GPL-3.0-or-later or Apache-2.0, used here under Apache-2.0 |
| spake2-java | LGPL-3.0, [source](https://github.com/MuntashirAkon/spake2-java) |
| Bouncy Castle | Bouncy Castle Licence (MIT) |
| Conscrypt | Apache-2.0 |

The last four are only used by remote control through wireless debugging, and Bouncy Castle (its TLS part) by WHIP for DTLS.
