package com.dywatch.app.chat;

import com.dywatch.app.chat.model.ChatMessage;
import com.dywatch.app.chat.model.Comment;
import com.dywatch.app.chat.model.Conversation;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class BridgeEventDispatcherTest {

    private static final class RecordingSink implements BridgeEventDispatcher.Sink {
        List<ChatMessage> messages;
        List<Conversation> conversations;
        List<Comment> comments;
        List<Comment> commentsMore;
        boolean atEnd;
        Boolean authOk;
        String authMsg;
        String authPendingMsg;
        String sentReqId;
        Boolean sentOk;
        String sentNote;
        String actionReqId;
        String actionName;
        Boolean actionOk;
        String actionDetail;
        String errorReqId;
        String errorMsg;
        String parseError;

        @Override public void onMessages(List<ChatMessage> list) { messages = list; }
        @Override public void onConversations(List<Conversation> list) { conversations = list; }
        @Override public void onComments(List<Comment> list) { comments = list; }
        @Override public void onCommentsMore(List<Comment> list, boolean end) {
            commentsMore = list;
            atEnd = end;
        }
        @Override public void onAuth(boolean ok, String message) {
            authOk = ok;
            authMsg = message;
        }
        @Override public void onAuthPending(String message) {
            authPendingMsg = message;
        }
        @Override public void onSent(String reqId, boolean ok, String note) {
            sentReqId = reqId;
            sentOk = ok;
            sentNote = note;
        }
        @Override public void onActionFinal(String reqId, String action, boolean ok,
                                            String before, String after, String detail) {
            actionReqId = reqId;
            actionName = action;
            actionOk = ok;
            actionDetail = detail;
        }
        @Override public void onNavigation(String type) {}
        @Override public void onHome(boolean ok) {}
        @Override public void onError(String reqId, String message) {
            errorReqId = reqId;
            errorMsg = message;
        }
        @Override public void onParseError(String error) { parseError = error; }
    }

    @Test
    public void dispatchesMessagesAndConversations() {
        RecordingSink sink = new RecordingSink();
        BridgeEventDispatcher.dispatch(
                "{\"type\":\"messages\",\"items\":[{\"dir\":\"out\",\"text\":\"hi\",\"time\":\"12:00\"}]}",
                sink);
        assertNotNull(sink.messages);
        assertEquals(1, sink.messages.size());
        assertEquals(ChatMessage.OUT, sink.messages.get(0).direction);
        assertEquals("hi", sink.messages.get(0).text);
        assertEquals("12:00", sink.messages.get(0).timeText);

        BridgeEventDispatcher.dispatch(
                "{\"type\":\"conversations\",\"items\":[{\"key\":\"k1\",\"name\":\"Alice\",\"lastMsg\":\"ok\",\"time\":\"刚刚\"}]}",
                sink);
        assertNotNull(sink.conversations);
        assertEquals(1, sink.conversations.size());
        assertEquals("Alice", sink.conversations.get(0).name);
    }

    @Test
    public void skipsActionIntermediatePhaseAndDeliversFinal() {
        RecordingSink sink = new RecordingSink();
        BridgeEventDispatcher.dispatch(
                "{\"type\":\"action\",\"action\":\"like\",\"phase\":\"navigating\",\"reqId\":\"r1\",\"ok\":false}",
                sink);
        assertNull("过程事件不应作为终态投递", sink.actionReqId);

        BridgeEventDispatcher.dispatch(
                "{\"type\":\"action\",\"action\":\"like\",\"reqId\":\"r1\",\"ok\":true,\"before\":\"0\",\"after\":\"1\",\"detail\":\"已翻转\"}",
                sink);
        assertEquals("r1", sink.actionReqId);
        assertEquals("like", sink.actionName);
        assertEquals(Boolean.TRUE, sink.actionOk);
        assertEquals("已翻转", sink.actionDetail);
    }

    @Test
    public void dispatchesSentAndErrorWithReqId() {
        RecordingSink sink = new RecordingSink();
        BridgeEventDispatcher.dispatch(
                "{\"type\":\"sent\",\"reqId\":\"s3\",\"ok\":true,\"note\":\"已发送\"}",
                sink);
        assertEquals("s3", sink.sentReqId);
        assertEquals(Boolean.TRUE, sink.sentOk);
        assertEquals("已发送", sink.sentNote);

        BridgeEventDispatcher.dispatch(
                "{\"type\":\"error\",\"reqId\":\"s4\",\"message\":\"找不到输入框\"}",
                sink);
        assertEquals("s4", sink.errorReqId);
        assertEquals("找不到输入框", sink.errorMsg);
    }

    @Test
    public void handlesCommentsMoreAndInvalidJson() {
        RecordingSink sink = new RecordingSink();
        BridgeEventDispatcher.dispatch(
                "{\"type\":\"commentsMore\",\"atEnd\":true,\"items\":[{\"name\":\"Bob\",\"text\":\"nice\",\"time\":\"1m\",\"likes\":\"2\"}]}",
                sink);
        assertNotNull(sink.commentsMore);
        assertTrue(sink.atEnd);
        assertEquals("Bob", sink.commentsMore.get(0).name);

        BridgeEventDispatcher.dispatch("not-json", sink);
        assertNotNull(sink.parseError);
        assertFalse(sink.parseError.isEmpty());
    }

    @Test
    public void dispatchesNullAuthAsPendingNotExpired() {
        RecordingSink sink = new RecordingSink();
        BridgeEventDispatcher.dispatch(
                "{\"type\":\"auth\",\"ok\":null,\"message\":\"checking\"}", sink);
        assertNull("ok=null 不得坍缩为 onAuth(false)", sink.authOk);
        assertEquals("checking", sink.authPendingMsg);
    }
}
