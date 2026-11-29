# Watch Sync branding

The original Sync Play mark uses mint sync arrows, a white play symbol and a navy
background. Original project artwork is covered by the repository's
[MIT license](../../LICENSE); provider/company trademarks remain their owners'.

- `watchsync-icon.svg` and `watchsync-banner.svg` are editable vector masters.
- `GenerateBranding.java` generates Android vectors, adaptive icons and the TV banner.
- The build uses committed resources and needs no desktop font or branding generator.

To regenerate with a JDK, explicitly choose a suitably licensed bold sans-serif TTF:

```sh
java -Djava.awt.headless=true android/branding/GenerateBranding.java /path/to/bold-sans-serif.ttf
```

No font file is distributed. Text is stored as outlines; review the chosen font's
terms and any lettering changes. Local previews belong in ignored captures.
See [Android TV icon/banner guidance](https://developer.android.com/design/ui/tv/guides/system/tv-app-icon-guidelines)
and [third-party notices](../../THIRD_PARTY_NOTICES.md).
