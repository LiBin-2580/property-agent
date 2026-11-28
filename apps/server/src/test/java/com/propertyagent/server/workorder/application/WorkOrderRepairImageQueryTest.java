package com.propertyagent.server.workorder.application;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class WorkOrderRepairImageQueryTest {
    @Test
    void reencodesSyntheticPngAndCapsDimensions() throws Exception {
        var original = new BufferedImage(1536, 480, BufferedImage.TYPE_INT_ARGB);
        var graphics = original.createGraphics();
        graphics.setColor(Color.BLUE);
        graphics.fillRect(0, 0, original.getWidth(), original.getHeight());
        graphics.dispose();
        var source = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(original, "PNG", source));

        byte[] copy = WorkOrderRepairImageQueryImpl.prepareImage(source.toByteArray());

        assertNotNull(copy);
        assertEquals(0xff, Byte.toUnsignedInt(copy[0]));
        assertEquals(0xd8, Byte.toUnsignedInt(copy[1]));
        assertTrue(copy.length <= 512 * 1024);
        BufferedImage pixels = ImageIO.read(new ByteArrayInputStream(copy));
        assertEquals(768, pixels.getWidth());
        assertEquals(240, pixels.getHeight());
        assertTrue(new Color(pixels.getRGB(300, 120)).getBlue() >= 240);
    }

    @Test
    void unreadableAndOversizedInputIsSkipped() throws Exception {
        assertNull(WorkOrderRepairImageQueryImpl.prepareImage("not an image".getBytes(StandardCharsets.UTF_8)));
        assertNull(WorkOrderRepairImageQueryImpl.prepareImage(new byte[10 * 1024 * 1024 + 1]));
    }
}
