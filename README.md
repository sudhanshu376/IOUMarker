# IOUMarker

In John Wick, a marker is a debt sealed by both sides that nobody can deny. This is that, for a bag of rice.

IOUMarker is an Android app for neighbours who owe each other goods and favours. Both people sign each IOU on their own phones and swap it by QR code. There is no bank, no money, no internet, no blockchain.

## Using it

1. **Add a neighbour.** Meet in person and scan each other's code.
2. **Write an IOU.** "I owe Ravi 1 bag of rice." You sign it, and Ravi scans your code.
3. **Ravi signs.** You scan Ravi's reply. Both phones now hold both signatures.
4. **Settle it** the same way. The person who was owed has to sign.

If you skip the last scan, tap **Sync now** on your neighbour's page next time you meet.

### Adding a witness

A witness is a third neighbour who signs to say "I saw both of them agree to this." It's optional.

1. Switch on **Allow a witness** when you write the IOU. The other person sees this before signing, so you both agree to it.
2. Once you've both signed, open the IOU, tap **Add a witness**, and let your witness scan the code. They need both of you in their neighbours.
3. They sign, and you each scan their code. All three phones now hold the IOU.

Everyone involved needs version 1.2 or newer.

### New phone

1. On the new phone, tap **Move from my old phone**. On the old one, open Neighbours, tap **Move to a new phone**, and scan the code.
2. On the old phone, tap **Send by Bluetooth** and pick the new phone. The file is encrypted, so only that phone can open it.
3. On the new phone, tap **Open the received file**.
4. Scan the new phone's code with the old one, then the old phone's last code with the new one.

The old phone then becomes read-only, and your neighbours don't need to do anything. Without Bluetooth, the old phone can show the ledger as a series of codes instead.

## What it can and can't promise

- **A signed IOU can't be altered or denied.** Changing one letter breaks the signature.
- **Nothing counts twice.** Scanning the same code again does nothing, and an IOU settles only once.
- **Deleting is detected, not prevented.** Each person's entries form a hash chain, and syncing shows a warning if a neighbour's history has gaps or was rewritten. Someone can still wipe their phone, but you keep your signed copy.
- **IOUs with other people stay private.** Neighbours see only hashes of them, unless you both allow a witness.
- **A signature proves which phone signed,** not who held it. The link to a person comes from meeting them.
- **A witness ties an IOU to real people** and keeps a spare copy. Their copy proves the IOU was made, not that it's still owed. They can't prove the rice was delivered, and a friend could witness something false.
- **A lost or broken phone can't be recovered.** Moving needs the old phone. Your neighbours' signed copies still prove old IOUs.
- **An IOU can't be passed on to a third person.** Offline, it could be given to two people at once.

## How it works

Every action (offer, accept, witness, settle, confirm, move) is an entry signed with ECDSA P-256. The key is created in Android Keystore and never leaves the phone. An entry contains the hash of its author's previous entry, and accepting or settling includes the hash of what is being answered.

To move to a new phone, the old phone encrypts the ledger for the new one and hands it to Android to send, so the app needs no Bluetooth or internet permission. Then it signs one last entry naming the new phone's key. The old key is retired, never copied, so two phones can't sign as the same person.

| Folder in `app/src/main/java/app/ioumarker` | |
|---|---|
| `core` | Entries, signing, chain, sync, transfer. Plain Kotlin, no Android |
| `data` | Database and Keystore |
| `qr` | Showing and scanning codes |
| `ui` | Screens |

## Building

You need JDK 17 or newer and the Android SDK. The app runs on Android 8 and up.

```
./gradlew testDebugUnitTest   # signing, chain, sync and transfer tests
./gradlew assembleRelease     # app/build/outputs/apk/release/
```

To sign a release, put a `keystore.properties` file in the project root with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Git ignores it. Always use the same key: Android refuses an update signed with a different one, and uninstalling erases the ledger.
