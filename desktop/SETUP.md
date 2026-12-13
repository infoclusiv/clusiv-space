# Clusiv Space desktop setup

Clusiv Space replaces Flow State / FlowSpace. Use the same browser origin (http://localhost:8000/) and existing Firebase client configuration. The existing Android application ID, signing key, Firebase project, database, collections and data schemas are intentionally unchanged for compatibility.

Before first launch after the rename, stop the old desktop server and run `py -3 scripts/migrate-clusiv-space-data.py` from the repository root. It copies and verifies existing local backups and settings from the legacy %LOCALAPPDATA%\FlowSpace directory to %LOCALAPPDATA%\Clusiv Space, leaving the source intact. Do not merge divergent folders manually. Existing backup filenames and envelope format remain readable; new desktop backups use ClusivSpace filenames and a Clusiv Space envelope. Android backup inspection accepts both old and new app names.

Keep firebase-config.local.json private; copy firebase-config.example.json and fill in the original web client config if setting up a new checkout. Never use service-account credentials. Use Abrir_Clusiv_Space.vbs or .cmd, and Crear_acceso_directo.vbs to create the new desktop shortcut. Migrate the old FlowSpace Windows Run entry to Clusiv Space after updating the local checkout location. Keep the old folder and backups until verification is complete. This is a branding migration, not a release approval.
