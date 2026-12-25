package app.wispy.patches.shared

import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

object Constants {
    val COMPATIBILITY_INSTAGRAM = Compatibility(
        name = "Instagram",
        packageName = "com.instagram.android",
        appIconColor = 0xFC483C,
        targets = listOf(
            AppTarget(
                version = "458.0.0.58.163",
            ),
        ),
    )
}
