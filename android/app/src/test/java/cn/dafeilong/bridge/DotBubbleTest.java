package cn.dafeilong.bridge;
import android.app.Notification;
import android.os.Bundle;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=36)
public class DotBubbleTest{
    @Test public void namesAndAliases(){
        assertTrue(DotBubble.isDotMarker("打开助手选项"));
        assertFalse(DotBubble.isDotMarker("打开设置"));
        assertEquals("大肥龙",DotBubble.alias("向 大肥龙 发消息"));
        assertEquals("Dragon",DotBubble.alias("Message Dragon"));
        assertEquals("",DotBubble.alias("Search"));
        assertTrue(DotBubble.matches("大肥龙","大肥龙"));
        assertTrue(DotBubble.matches("New message from Dragon","Dragon"));
        assertFalse(DotBubble.matches("ChatGPT","Dragon"));
    }
    @Test public void fullNotificationTextWins(){
        Notification n=new Notification();n.extras=new Bundle();
        n.extras.putCharSequence(Notification.EXTRA_TEXT,"truncated");
        n.extras.putCharSequence(Notification.EXTRA_BIG_TEXT,"full message");
        assertEquals("full message",DotBubble.body(n));
    }
}
