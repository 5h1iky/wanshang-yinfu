package com.dywatch.app.ui;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** QuickReplyTexts 默认值、空槽隐藏与越界清洗单元测试。 */
public class QuickReplyTextsTest {

    @Test
    public void 默认文案就是老聊天页那套() {
        assertArrayEquals(new String[]{"好", "在忙", "稍等", "😂"}, QuickReplyTexts.defaults());
    }

    @Test
    public void 默认值返回副本_改它不影响下一次() {
        String[] a = QuickReplyTexts.defaults();
        a[0] = "改坏了";
        assertEquals("好", QuickReplyTexts.defaults()[0]);
    }

    @Test
    public void 槽位键是四个独立键() {
        assertEquals("qr_1", QuickReplyTexts.key(1));
        assertEquals("qr_4", QuickReplyTexts.key(4));
    }

    @Test
    public void 清洗_去首尾空白与换行() {
        assertEquals("在忙", QuickReplyTexts.sanitize("  在忙 \n"));
        assertEquals("稍等", QuickReplyTexts.sanitize("稍\n等"));
        assertEquals("", QuickReplyTexts.sanitize(null));
        assertEquals("", QuickReplyTexts.sanitize("   "));
    }

    @Test
    public void 清洗_超长截断到上限() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 40; i++) sb.append("字");
        assertEquals(QuickReplyTexts.MAX_LEN, QuickReplyTexts.sanitize(sb.toString()).length());
    }

    @Test
    public void 补齐到四个槽位_少的补空() {
        String[] out = QuickReplyTexts.normalize(new String[]{"好"});
        assertEquals(4, out.length);
        assertEquals("好", out[0]);
        assertEquals("", out[1]);
        assertEquals("", out[3]);
    }

    @Test
    public void 多余的槽位被丢掉_不会越界() {
        String[] out = QuickReplyTexts.normalize(new String[]{"a", "b", "c", "d", "e", "f"});
        assertEquals(4, out.length);
        assertEquals("d", out[3]);
    }

    @Test
    public void null_数组也能得到四个空槽() {
        String[] out = QuickReplyTexts.normalize(null);
        assertEquals(4, out.length);
        for (String s : out) assertEquals("", s);
    }

    @Test
    public void 留空即隐藏_空判据认空白串() {
        assertTrue(QuickReplyTexts.isEmpty(""));
        assertTrue(QuickReplyTexts.isEmpty("   "));
        assertTrue(QuickReplyTexts.isEmpty(null));
        assertFalse(QuickReplyTexts.isEmpty("好"));
    }

    @Test
    public void 摘要在全空时给出说明而不是空串() {
        assertEquals("好 / 在忙", QuickReplyTexts.summary(new String[]{"好", "在忙", "", "  "}));
        assertEquals("（全部留空 = 不显示快捷条）", QuickReplyTexts.summary(new String[]{"", "", "", ""}));
    }

    @Test
    public void 计数只数有内容的槽位() {
        assertEquals(2, QuickReplyTexts.countNonEmpty(new String[]{"好", "", "稍等", "  "}));
        assertEquals(0, QuickReplyTexts.countNonEmpty(null));
    }

    @Test
    public void 按槽位取默认值_越界给空串() {
        assertEquals("好", QuickReplyTexts.defaultOf(1));
        assertEquals("😂", QuickReplyTexts.defaultOf(4));
        assertEquals("", QuickReplyTexts.defaultOf(0));
        assertEquals("", QuickReplyTexts.defaultOf(5));
    }
}
