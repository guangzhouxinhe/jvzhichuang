# Image Timeout Release 2026-12-06

- Host: 106.52.2.124; public entry: https://aigc.h-xz.cn/.
- Current release: `/opt/antv/releases/image-timeout-180s-20261206`.
- Previous release: `/opt/antv/releases/normalization-bindings-20261206`.
- Backup: `/opt/antv/backups/image-timeout-180s-20261206` (previous JAR, previous release path, manifest).
- Base JAR SHA-256: `477bcac25c5f88c413d51bb8b02525210c1df2b9468a0748ca129ecada0dbea4`.
- Released JAR SHA-256: `d16f9ef9ecd8dba698519fd8483f3b930e329bd4be5e38666f1d668502749371`.
- Compiled only the image timeout adapters, async coordinator/client/store, image execution handler, free creation handler and shared timeout constant against the current production JAR. Unrelated JAR entries were preserved and compared before switching.
- Image generation timeout: 180 seconds; timeout releases reserved user points and does not automatically resubmit generation. Task center uses the existing error-message rendering.
- No frontend changes, schema migrations, production configuration changes or historical task repair.
- No active execution tasks were observed before release; running executions were rechecked after stopping the service and before switching.
- Post-release checks: current symlink and SHA-256 match; service active/running; NRestarts=0; local health UP; unauthenticated current-user endpoint 401; public homepage 200.
- Java 17 compilation completed. Per user instruction, automated tests and paid generation were not run; timeout, point release and UI acceptance remain with the user.
- Rollback: atomically switch `/opt/antv/current` to the previous release, restart `antv`, then repeat health checks. The previous release and backup remain available.
