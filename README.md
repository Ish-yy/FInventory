# Finventory

Finventory is an offline-first desktop inventory and sales tracker for fish vendors. It is built with Java 21, JavaFX, and SQLite. Data is saved on the computer; no internet connection or remote service is required.

## Requirements

- JDK 21
- Maven 3.9 or newer

## Run

```bash
mvn clean javafx:run
```

On first launch, create a local account with a username of at least 3 characters and a password of at least 8 characters. Later launches show the login screen. Passwords are stored as salted PBKDF2-HMAC-SHA-256 hashes, never as plain text.

## MVP features

- Add incoming fish stock and yesterday's leftover stock, measured in kilograms.
- Record fish sales by kilograms and price per kilogram. Sales are rejected if they exceed available stock.
- View per-fish available and sold kilograms, plus today's sales total.
- Edit and delete stock and sales records. Stock changes that would leave recorded sales unsupported are rejected.
- Local SQLite persistence, available without internet.

## Data location

The database is created at `~/.finventory/finventory.db` (or the equivalent home directory on your operating system). Back up this file to preserve your records. Keep it private because it contains business records and password hashes.

## Current scope

This initial MVP implements the P0 requirements. Capital, expenses, profit/loss calculations, daily/weekly reports, and encrypted backups are planned follow-up features. The application currently supports one local account per database.
