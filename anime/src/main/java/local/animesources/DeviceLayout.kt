package local.animesources

internal enum class DeviceLayout { Television, TabletLandscape, TabletPortrait, Phone }

internal fun deviceLayout(television: Boolean, smallestWidth: Int, width: Int, height: Int): DeviceLayout = when {
    television -> DeviceLayout.Television
    smallestWidth < 600 -> DeviceLayout.Phone
    width >= 900 && width > height -> DeviceLayout.TabletLandscape
    else -> DeviceLayout.TabletPortrait
}

internal fun tabletGridColumns(contentWidth: Int) = (contentWidth / 180).coerceIn(2, 6)
