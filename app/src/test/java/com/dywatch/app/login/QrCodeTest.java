package com.dywatch.app.login;

import com.google.zxing.common.BitMatrix;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class QrCodeTest {

    @Test
    public void encode_producesSquareMatrixAtLeastRequestedSize() throws Exception {
        BitMatrix m = QrCode.encode("http://192.168.1.10:54321/?t=0123456789abcdef0123456789abcdef", 200);
        assertEquals(m.getWidth(), m.getHeight());
        assertTrue(m.getWidth() >= 200);
        boolean hasBlack = false;
        boolean hasWhite = false;
        for (int y = 0; y < m.getHeight() && !(hasBlack && hasWhite); y++) {
            for (int x = 0; x < m.getWidth(); x++) {
                if (m.get(x, y)) hasBlack = true;
                else hasWhite = true;
            }
        }
        assertTrue("二维码应同时包含黑白模块", hasBlack && hasWhite);
    }

    @Test(expected = IllegalArgumentException.class)
    public void encode_rejectsEmptyContent() throws Exception {
        QrCode.encode("", 128);
    }
}
