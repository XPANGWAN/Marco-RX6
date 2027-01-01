# MARCO RX6 8.90

## Browser navigation
- Fixed Android system Back so leaving an advertising popup returns to the previous browser tab instead of closing the browser.
- Added popup-to-opener tab tracking and routed Android predictive Back through browser navigation.
- Preserved normal page-history navigation and browser cleanup behavior.

## Game engagement counters
- Fixed Firestore counter reads for game views and downloads, while keeping ratings document reads and existing write paths.

## MARCO | GAMES

مع دخول عام 2027 نسأل الله أن يجعله عامًا مليئًا بالخير والبركة وأن يكتب لنا ولكم التوفيق والنجاح ويحقق أمانيكم ويجبر خواطركم ويحفظ لكم أحبابكم 🤲🏻❤️

شكرًا لكل من كان جزءًا من عائلتنا وبإذن الله القادم أجمل وأفضل ومفاجآتنا لكم مستمرة 🔥

دمتم بخير وفي حفظ الرحمن 🤍

RX6/TEAM

## Validation
- Unit tests passed.
- Android lint passed.
- Signed ARM64, ARM32, and Universal APK builds and certificate checks passed.
- Native payload integrity checks passed.
- Version code: 107.
