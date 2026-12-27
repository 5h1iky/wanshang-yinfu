package com.dywatch.app.login;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

public class LanAddressPickerTest {

    @Test
    public void score_excludesLoopbackLinkLocalCellularAndVpn() {
        assertTrue(LanAddressPicker.score("wlan0", new byte[]{127, 0, 0, 1}, true, false, false, false) <= 0);
        assertTrue(LanAddressPicker.score("wlan0", new byte[]{(byte) 169, (byte) 254, 1, 2}, false, true, false, false) <= 0);
        assertTrue(LanAddressPicker.score("rmnet_data0", new byte[]{10, 42, 0, 8}, false, false, true, false) <= 0);
        assertTrue(LanAddressPicker.score("tun0", new byte[]{10, 8, 0, 2}, false, false, true, false) <= 0);
        assertTrue(LanAddressPicker.score("ccmni0", new byte[]{(byte) 192, (byte) 168, 1, 2}, false, false, true, false) <= 0);
        assertTrue(LanAddressPicker.score("seth_lte0", new byte[]{(byte) 192, (byte) 168, 1, 2}, false, false, true, false) <= 0);
        assertTrue(LanAddressPicker.score("wwan0", new byte[]{(byte) 192, (byte) 168, 1, 2}, false, false, true, false) <= 0);
        assertTrue(LanAddressPicker.score("clat4", new byte[]{(byte) 192, (byte) 168, 1, 2}, false, false, true, false) <= 0);
        assertTrue(LanAddressPicker.score("svnet0", new byte[]{(byte) 192, (byte) 168, 1, 2}, false, false, true, false) <= 0);
        assertTrue(LanAddressPicker.score("wlan0", new byte[]{8, 8, 8, 8}, false, false, false, false) <= 0);
    }

    @Test
    public void score_prefersWifiPrivateIpv4OverHotspotAndEthernet() {
        int wlan192 = LanAddressPicker.score("wlan0", new byte[]{(byte) 192, (byte) 168, 1, 23}, false, false, true, false);
        int ap192 = LanAddressPicker.score("ap0", new byte[]{(byte) 192, (byte) 168, 43, 1}, false, false, true, false);
        int eth172 = LanAddressPicker.score("eth0", new byte[]{(byte) 172, 16, 0, 5}, false, false, true, false);
        int wlan10 = LanAddressPicker.score("wlan0", new byte[]{10, 0, 0, 9}, false, false, true, false);

        assertTrue(wlan192 > ap192);
        assertTrue(ap192 > eth172);
        assertTrue(wlan192 > wlan10);
        assertTrue(wlan10 > 0);
    }
}
