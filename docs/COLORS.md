# Watch Face Colors

The phone accepts six-digit RGB or eight-digit ARGB hex (alpha first), and
comma-separated decimal RGB channels from 0 to 255. Colors normalize to lowercase
`#aarrggbb`. Recent colors retain most-recent-use order, deduplicate normalized
values, survive recreation and backup restore, and keep at most eight entries.
Legacy unordered recent colors migrate in deterministic order.

Contrast warnings use sRGB relative luminance after compositing alpha on black.
Ratios below 4.5:1 warn but do not prevent intentional use.

## Architecture Decision

Keep the deployed resource-only WFF v2 face. Its twenty declared palette entries
for hour, minute and second are selected in the native Wear OS / Pixel Watch face
editor. The phone's hex/RGB colors and presets are previews, not native editor
writes. A complication/configuration acknowledgement confirms only app-owned
content storage; it does not prove a native color selection or rendered output.

Arbitrary phone colors are preview-only. Do not claim they have been applied to
the WFF face or replace the face with deprecated code-based rendering to do so.
Dynamic WFF generation / Watch Face Push is a separate architecture and is not
part of this release.

References:
- [WFF setup and resource-only bundles](https://developer.android.com/training/wearables/wff/setup)
- [User configurations and color options](https://developer.android.com/training/wearables/wff/personalization/user-configurations)

Active timer colors identify the actual phase, independent of configured duration:
focus blue, short break yellow, long break green, and panic red. Ambient remains
the independent dim clock. Real editor previews and runtime output still need a
physical watch check.
