# DJ Lab (debug builds only)

Plays one DJ move at a time, on songs you choose, as many times as you like. It lives in `app/src/debug`, so release builds don't contain it.

## Get it

```bash
./gradlew :app:assemblePhoneFullDebug   # or assembleTvFullDebug
```

The debug build installs beside the released app as **FireTheDJ Debug**, with its own library, and adds a second icon, **DJ Lab**. On a TV both are among the apps, and everything works with the remote.

## Use it

1. Open DJ Lab and press **Play**. It starts with two loops made in code, which pass every condition of both new moves.
2. **Bypass** plays the same moment with a plain cut instead, from the same place.
3. For your own songs, add them in FireTheDJ Debug first. Then pick A and B, or press **Find songs that fit**.

| Control | What it does |
|---|---|
| Move | The one-beat cut, the vocal tease, or any mix recipe. Word play and the Double start are left out: they are timed by their own planners |
| Jump to the move | Starts one bar before it |
| Loop | Plays the same moment again when it ends |
| Seed | The same seed always gives the same moment. Another seed can pick another variant |
| Separate the voice first | Shown when stem separation is on and both songs are your own. Waits for the voices, so the first pass already plays from stems |
| Conditions | Each condition with its value: green passes, red is why it won't play |
| Switches | Turn a move off, or ignore the conditions. Ignoring them is unsafe: the result can be out of key or off the beat. All go back to normal when the Lab closes |
| Log | Everything planned and played, with the decks' distance in ms. Copy or share it |

The timeline shows what is scheduled on both decks (A orange, B blue) and where the sound is now. It is drawn from the plan the decks play, not a copy. Opening the Lab stops a set playing in the debug app, and leaving it stops the Lab.

## Before a release

```bash
tools/check-no-lab.sh app/build/outputs/apk/*/release/*.apk
```

It looks for the Lab in each APK's code, manifest and resources, and fails if it finds any. Run it on a debug APK to see it fail.
