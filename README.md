# Courts (CourtReserve for Light Phone III)

Book, cancel, and manage your CourtReserve courts from a Light Phone III.

## Setup on the phone

1. In a browser, open your club’s CourtReserve booking page. Copy the URL  
   (`https://…courtreserve.com/Online/Reservations/Bookings/{orgId}?sId=…`).
2. Open **Courts**, paste that link, enter your CourtReserve email, then password.
3. Home shows upcoming bookings. **BOOK** reserves an open slot. Open a booking to cancel.

## Build

```bash
source scripts/android-env.sh
./gradlew :tool:check :tool:assembleDebug
```

SDK is vendored at `vendor/light-sdk` (submodule).

## Privacy

The tool only contacts `*.courtreserve.com`. Passwords and cookies stay on-device and are never logged. Sign out clears the session.
