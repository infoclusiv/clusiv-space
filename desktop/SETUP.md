# Desktop setup — Flow State (FlowSpace 3.0 RC1)

Keep the original installation and close its server before launching this copy. The local server remains at `http://localhost:8000/`; browser origin, backup directory `%LOCALAPPDATA%\FlowSpace\Backups`, and legacy startup registry key remain unchanged.

Copy `firebase-config.example.json` to `firebase-config.local.json` and fill it with the original Firebase **web client** configuration for this project. Never place service-account credentials or private keys here. The local file is ignored by Git. This version is still tied to the original project/database identifiers; do not use it as an emulator test client.

Use the existing Windows launcher `Abrir_FlowSpace.vbs`. Do not run both versions together. Do not change startup settings or delete the original installation before validation. See `LEEME.txt` for legacy features.

## Windows shortcut migration

Run `Crear_acceso_directo.vbs` from this checkout to create `Flow State.lnk` on the Windows desktop, pointing to this checkout's launcher. This does not delete the old `FlowSpace.lnk`, change the startup registry setting, or move backups. Close the old server before using the new shortcut. The original installation and the current startup entry should be preserved until their destinations are verified. The project owner confirmed the migrated desktop displays reminders and the original profile photo after commit 87a8bb8 on 2026-12-13. Notes, calendar, backups and automatic startup require separate verification.
