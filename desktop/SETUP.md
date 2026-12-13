# Desktop setup — Flow State (FlowSpace 3.0 RC1)

Keep the original installation and close its server before launching this copy. The local server remains at `http://localhost:8000/`; browser origin, backup directory `%LOCALAPPDATA%\FlowSpace\Backups`, and legacy startup registry key remain unchanged.

Copy `firebase-config.example.json` to `firebase-config.local.json` and fill it with the original Firebase **web client** configuration for this project. Never place service-account credentials or private keys here. The local file is ignored by Git. This version is still tied to the original project/database identifiers; do not use it as an emulator test client.

Use the existing Windows launcher `Abrir_FlowSpace.vbs`. Do not run both versions together. Do not change startup settings or delete the original installation before validation. See `LEEME.txt` for legacy features.
