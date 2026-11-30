# MARCO RX6 — Third-party notices

MARCO RX6 uses Android, Kotlin, Firebase, Google Play services, and AndroidX
components. These components are not owned by the MARCO RX6 project and remain
subject to their respective copyright notices and license terms.

## Direct dependencies currently declared in the Android Gradle build

The following is a preliminary inventory of direct dependencies visible in
`app/build.gradle.kts`. It is not a complete inventory of resolved
transitive dependencies, bundled SDK contents, fonts, images, or other assets.

| Dependency family / artifact | License information |
|---|---|
| Firebase Android SDK (Auth, App Check, Firestore, Messaging; Firebase BoM) | Firebase SDK components are generally distributed under the Apache License 2.0; verify the license for each resolved artifact and version. |
| AndroidX Activity, Core KTX, SwipeRefreshLayout, WorkManager | Generally Apache License 2.0; retain the notices supplied with the resolved artifacts. |
| Google Play services Auth | Generally Apache License 2.0; retain the notices supplied with the resolved artifact. |
| JUnit 4.13.2 (test only) | Eclipse Public License 1.0, with the alternative GNU General Public License version 2.0 with Classpath Exception as stated by the project. |
| org.json 20240303 (test only) | JSON License; review the license text distributed with the exact artifact. |

## Build plugins and tooling

The build also declares the Android Gradle Plugin, Kotlin Gradle Plugin, and
Google Services Gradle Plugin. Their licenses and notices are separate from
the application source and must be retained in accordance with the exact
versions distributed by their respective projects.

## Required handling

- Third-party components retain their original copyright holders and license
  terms.
- Do not remove, rewrite, or misattribute upstream copyright or license
  notices.
- When redistributing a component, comply with its applicable license,
  including attribution, notice, source-distribution, and patent terms where
  required.
- A dependency's license does not grant rights to MARCO RX6 branding or to
  unrelated proprietary project code.
- This file is a preliminary direct-dependency guide, not a generated
  software bill of materials (SBOM) and not a substitute for checking the
  exact resolved dependency graph.

Before publishing a release, generate and review the complete resolved
dependency/license report for that release, including transitive dependencies
and any bundled assets. Add the corresponding upstream license texts and
notices when required by those licenses.

Official license references:

- [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0)
- [Eclipse Public License 1.0](https://www.eclipse.org/legal/epl-v10.html)
- [GNU GPL version 2](https://www.gnu.org/licenses/old-licenses/gpl-2.0.html)
- [JSON License](https://www.json.org/license.html)

If a particular dependency ships a different license or additional notice,
the license and notice shipped with that exact dependency version control.