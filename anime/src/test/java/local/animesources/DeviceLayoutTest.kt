package local.animesources

import org.junit.Assert.*
import org.junit.Test

class DeviceLayoutTest {
    @Test fun tvNeverUsesTheTabletLayoutEvenWithLargeResolution() {
        assertEquals(DeviceLayout.Television, deviceLayout(true, 960, 1920, 1080))
    }
    @Test fun pad5RotatesBetweenTwoColumnsAndAStackedPage() {
        assertEquals(DeviceLayout.TabletLandscape, deviceLayout(false, 711, 1138, 711))
        assertEquals(DeviceLayout.TabletPortrait, deviceLayout(false, 711, 711, 1138))
        assertEquals(DeviceLayout.TabletPortrait, deviceLayout(false, 600, 800, 600))
    }
    @Test fun widePhoneAndSplitWindowDoNotProduceAnUnusableTabletPane() {
        assertEquals(DeviceLayout.Phone, deviceLayout(false, 411, 915, 411))
        assertEquals(DeviceLayout.TabletPortrait, deviceLayout(false, 711, 700, 711))
        assertEquals(2, tabletGridColumns(400))
        assertEquals(5, tabletGridColumns(940))
        assertEquals(6, tabletGridColumns(1600))
    }
}
