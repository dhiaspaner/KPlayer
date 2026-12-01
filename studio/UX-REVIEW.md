# KPlayer Studio UX review

This review describes the Phase 4 fixture prototype. The gallery and app remain accessible from the view menu. The [playback integration guide](INTEGRATION.md) documents the current hosts and verification.

## Findings from the running prototype

| Area | Observed in the previous composition | Change and review result |
| --- | --- | --- |
| Discover and Details | Entering a player left the return destination ambiguous. | Selecting **View details** opens the featured item. **Minimize** returns to browsing with the active item in the mini-player. Escape from the player returns to the preceding detail page. The selected primary destination stays marked in both layouts. |
| Library | At 360 dp the filters and ordering controls pushed the first result toward the bottom edge. Returning from the player could restart the browsing position. | **Filter & sort** discloses secondary choices on narrow layouts. Search, the result count and the first artwork are visible together. Search, collection, category, view mode and scroll position survive the round trip. |
| Video | Secondary controls competed with transport, and the player gave little guidance about how to leave it. | **Options** groups volume, speed and fixture states. The viewport retains a control-visibility action over the artwork. One right-arrow press advances a focused timeline by one second. Unsupported actions have disabled or omitted controls. |
| Audio and mini-player | Tall compact artwork pushed transport down the page. The mini-player’s expand affordance was easy to miss. | Compact audio places the timeline and transport directly below a smaller square cover. The mini-player names the expand action and keeps play and dismiss separate. Restoring it preserves the selected item, part, position and speed. |
| Playback Inspector | Session metadata appeared before the recent trace. Narrow layouts lost the visual connection to the player. | The compact sheet leaves the underlying context visible. The expanded panel sits beside the player. Source, position, policy and an active error precede recent events. Session metadata is available on demand. Events appear newest first and expand independently, including events with the same displayed time. |
| Playground | The scenario preview had no direct path to its diagnostic events. | **Inspect events** opens the selected scenario’s fixture trace. Choosing **Network failure** exposes a timeout detail. Closing the inspector returns to the same scenario, with the browsing mini-player intact. **Integration notes** explains the eventual behavior. |
| Settings | Choosing a control appearance required leaving Settings to see its effect. | **Preview controls** shows the selected Cinema, Broadcast or Classic layout in place. The preview and choice survive navigation. **Reduced** removes Studio’s animated travel and shows a static loading indicator. |

## Paths to review

1. **Discover** → **View details** → **Play film**. Seek, open **Inspector**, then close it. Try Escape to return to Details or **Minimize** to return to Discover.
2. In **Library**, select **Saved media** and filter to **Audio**. Open *Atlas of the night*, choose **Listen** and select **1.5×**. Minimize, browse and use **Open player** to restore the same session.
3. In **Playground**, select **Error handling** → **Network failure** → **Inspect events**. Filter to **Error**, expand **Show details**, then close the inspector. Compare the active error and event detail.
4. In **Settings**, choose **Broadcast** and **Preview controls**. Change appearance with the preview open. The equivalent **Player customization** scenario in Playground has its own independent fixture selection.

## Rendered comparison

Each overview contains Discover, Media Details, Video Player, Audio Player, Library, Playground, Playback Inspector and Settings. Open the adjacent directory for individual full-resolution captures. The dimensions below are logical window sizes. The desktop renderer produced images at twice that resolution.

| Review size | Overview | Individual screens |
| --- | --- | --- |
| Compact phone · 360 × 800 | [Contact sheet](review/phase4/compact.jpg) | [Compact](review/phase4/compact/) |
| Large phone · 430 × 932 | [Contact sheet](review/phase4/large-phone.jpg) | [Large phone](review/phase4/large-phone/) |
| Landscape phone · 844 × 390 | [Contact sheet](review/phase4/landscape.jpg) | [Landscape](review/phase4/landscape/) |
| Tablet · 1024 × 768 | [Contact sheet](review/phase4/tablet.jpg) | [Tablet](review/phase4/tablet/) |
| Desktop · 1440 × 900 | [Contact sheet](review/phase4/desktop.jpg) | [Desktop](review/phase4/desktop/) |
| Large desktop · 1920 × 1080 | [Contact sheet](review/phase4/wide.jpg) | [Large desktop](review/phase4/wide/) |

The previous compact and desktop captures provide a direct comparison for control placement, inspector density and the Library fold. [Previous compact overview](review/compact.jpg) · [Previous desktop overview](review/desktop.jpg)

## Verification

The review used the running Compose Desktop application and separate pointer-driven walkthroughs of all four journeys. In the video walkthrough, clicking the center of the 24-minute timeline and pressing Right produced 12:01. Closing the inspector preserved that position. Escape returned to the preceding Details page. Fullscreen retained the same timeline and accessible controls while the artwork filled the remaining window. [Fullscreen walkthrough capture](review/phase4/fullscreen.jpg)

The 18 passing JVM tests cover accessible slider actions, pointer input, independent mini-player targets, disabled actions, navigation, scroll restoration, filter selection, duplicate event timestamps and Settings persistence. A 360 dp test uses a long player title and 160% text. Contrast checks cover representative text and action-label token pairs at 4.5:1. Android, iOS and Wasm received compilation checks. Native input methods, keyboard insets and screen-reader behavior still need device-level review.
