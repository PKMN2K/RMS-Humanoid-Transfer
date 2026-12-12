# Humanoid Animation Transfer

This is an independent edition of [Retera's Model Studio](https://github.com/Retera/ReterasModelStudio). It starts from upstream master. The original import commands remain available.

## Windows 10 or 11, 64-bit

Open the [latest successful build](https://github.com/PKMN2K/RMS-Humanoid-Transfer/actions/workflows/humanoid.yml) and download **RMS-Humanoid-Transfer-Windows-x64** under Artifacts while signed into GitHub. Extract the entire ZIP before launching **RMS-Humanoid-Transfer.exe**. Keep the app and runtime folders beside the executable. The Windows package includes Java 17. RMS may prompt for Warcraft III data on first use. The separate Java 17 artifact contains the standalone JAR.

## Repair a replacement driver or other pasted part

The matrix and bone parent control motion. A separate opacity track controls when the driver disappears. You can repair an already edited vehicle even after deleting the original driver.

1. Open the vehicle. Select the replacement torso and head, or choose them by geoset and texture in the next step. If the driver and chassis share a single geoset, first select just the driver's faces, right-click in the viewport and choose **Split Geoset**. For future pastes, enable **Tools → Keep Pasted Geosets Separate** before pasting to prevent merging by material.
2. Open **Tools → Match Death and Decay…** and check only the replacement geosets. A **Partial** selection still changes the entire checked geoset.
3. **Automatic** looks for a normally visible part that disappears and shows its name below the preview. Choose **Follow** to pick the reference yourself. Turn on **Hide throughout every Decay sequence** if the driver should disappear before the wreck does.
4. If the vehicle stays visible, choose **Fade on Death, hide during Decay**. The fade begins 80% of the way through Death or Dissipate by default. Adjust the percentage as needed. Automatic also uses this option when no fading part is found.
5. Preview **Death**, **Decay Flesh**, **Decay Bone** and **Stand** where available. Toggle **Show original** to compare, then uncheck it. Choose **Apply to selected parts** and **File → Save As**. Cancel or Escape discards the preview. One Undo reverses the whole repair.

The repair writes opacity on the checked geosets. It leaves bones, matrices and shared materials alone. It uses existing Death, Decay and Dissipate sequences, including variants, and creates no corpse geometry or missing animations. Reference timing uses geoset opacity and the first material layer. Curves with different interpolation may be sampled. A Decay clip with no local reference keys defaults to hidden. Check the preview for alternate forms, multi-layer materials and special effects. The tool blocks conflicting sequence ranges and global opacity on a target.

## Transfer an animation

1. Open your **receiving** MDL or MDX model and keep it active. You can open the donor first or use Browse in the dialog.
2. Choose **Tools → Humanoid Animation Transfer…**. Select the donor and a sequence. The receiver plays the pending result in a loop.
3. Check the shoulders, feet, attachments and alternate forms. Try half speed. For a wrong joint, double-click its **Receiver** cell and choose another joint or **Skip**. A joint can have only one donor. **Auto-match** resets your edits.
4. Leave **Receiver visibility** on Automatic or select a sequence from the receiver to use its visibility timing. Try disabling **Align rest pose** if the models already use matching joint axes. Disable **Scale motion** for literal translation distances.
5. **Add animation** accepts the preview. **Add and continue** accepts that clip and previews the next donor clip with the same mapping. **Close** or Escape discards only the current preview. Each accepted clip has its own Undo/Redo step. Use **File → Save As** to keep a separate model file.

## What the tool changes

- It appends a uniquely named sequence after existing intervals and loose keys. The target retains its mesh, skin weights, pivots, bone hierarchy and existing keyframes. Neither input file is written during transfer.
- Unique names and common Warcraft, Biped and Mixamo aliases are matched first. Position estimates use normalized Z-up pivots and parent relationships. Review the rows marked **Pivot**. Ambiguous or unsupported joints may require a manual match.
- It evaluates the donor hierarchy at the original key times and at about 30 Hz between them, then computes local rotations, translations and scales in the receiver hierarchy. Unmapped animated ancestors can still move matched descendants. Recognized limb directions and facing can compensate for different rest poses. Translation scale uses the median ratio of corresponding joint distances.
- It preserves existing interpolation modes and generates compatible controls for new keys. Sampling approximates curves. Fast motion, long clips, stepped receiver tracks and nonuniform scales may require adjustment.
- Automatic visibility uses receiver animation names, animation families and alternate forms. It retimes geoset alpha, material alpha and object visibility from the receiver. With no suitable decay sequence, it recognizes common Gutz, Guts and Corpse textures for Decay Bone and falls back to fading the body. Missing Death and Decay Flesh sequences use an available living pose as a starting point. No missing mesh is created.
- Global sequences are protected. The tool does not import donor meshes, effects, sounds, event tracks or cameras. Bounds are copied from receiver data. Recalculate extents if the new pose exceeds the old bounds.
- This is a forward-kinematic transfer, without foot locking or automatic contact constraints. Highly unusual rigs, different joint axes, missing limbs, non-inheriting rotation or translation and unnamed accessory chains can need manual edits. A successful transfer does not establish in-game playback for every rig.

## Build and verification

Use a JDK 17 installation and the Gradle wrapper. Run `./gradlew :matrixeater:dist` or `gradlew.bat :matrixeater:dist` on Windows. The workflow builds the Windows app and runs `verification/TransferChecks.java`, `verification/Playback.java` and `verification/DriverChecks.java` against the packaged editor. Checks use small generated fixtures and exercise both model formats. Playback checks evaluate a 17-joint rig rotated 90 degrees at double size through the RMS render hierarchy. Driver checks delete the old driver and exercise pasting, visibility, preview, undo, redo, and saved MDL and MDX playback. These tests do not require game files.
