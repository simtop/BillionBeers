# Dev Favorites

Run `make install MODULE=:app-dev-favorites` and open **Dev: Favorites**.
Favorites shows Harbor Pale and Night Porter offline. Taps stay on this screen.
Each new process starts with a fresh in-memory repository.

To see the empty state, change `initialBeers = favorites` to
`initialBeers = emptyList()` in `di/DevFakesModule.kt`, reinstall and reopen.
Restore the original argument and reinstall to bring back both rows.
