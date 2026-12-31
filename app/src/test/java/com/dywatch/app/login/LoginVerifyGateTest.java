package com.dywatch.app.login;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LoginVerifyGateTest {

    @Test
    public void singleFlightRejectsConcurrentAttemptUntilCompleted() {
        LoginVerifyGate gate = new LoginVerifyGate(15_000L);
        String tok = gate.begin(1_000L);
        assertNotNull(tok);
        assertTrue(gate.isInFlight());
        assertNull(gate.begin(2_000L));

        assertFalse(gate.matchesActiveToken("wrong-token"));
        assertFalse(gate.complete("wrong-token"));
        assertTrue(gate.isInFlight());

        assertTrue(gate.matchesActiveToken(tok));
        assertTrue(gate.complete(tok));
        assertFalse(gate.isInFlight());
        // 令牌一次性消费，重复回传必须被拒绝
        assertFalse(gate.complete(tok));
    }

    @Test
    public void timeoutReleasesLockAndRejectsLateCallback() {
        LoginVerifyGate gate = new LoginVerifyGate(15_000L);
        String tok1 = gate.begin(1_000L);
        assertNotNull(tok1);

        assertTrue(gate.expireIfActive(tok1));
        assertFalse(gate.isInFlight());
        // 超时后迟到的旧回调必须被丢弃
        assertFalse(gate.complete(tok1));

        String tok2 = gate.begin(16_500L);
        assertNotNull(tok2);
        assertNotEquals(tok1, tok2);
        // 旧超时任务不能误杀新校验
        assertFalse(gate.expireIfActive(tok1));
        assertTrue(gate.isInFlight());
        assertTrue(gate.complete(tok2));
    }

    @Test
    public void staleAttemptAutoRecoversOnNextBeginOrResume() {
        LoginVerifyGate gate = new LoginVerifyGate(15_000L);
        String tok1 = gate.begin(1_000L);
        assertNotNull(tok1);

        assertFalse(gate.expireIfStale(15_999L));
        assertTrue(gate.isInFlight());

        String tok2 = gate.begin(16_000L);
        assertNotNull(tok2);
        assertNotEquals(tok1, tok2);
        assertFalse(gate.complete(tok1));
        assertTrue(gate.complete(tok2));
    }

    @Test
    public void resetClearsInFlightState() {
        LoginVerifyGate gate = new LoginVerifyGate(15_000L);
        String tok = gate.begin(500L);
        assertNotNull(tok);
        gate.reset();
        assertFalse(gate.isInFlight());
        assertFalse(gate.complete(tok));
    }

    @Test
    public void loginActivity_startsVerifyAsSoonAsWarmedAndSessionPresent() {
        assertFalse(LoginActivity.shouldStartVerify(false, "sessionid=abc"));
        assertFalse(LoginActivity.shouldStartVerify(true, null));
        assertFalse(LoginActivity.shouldStartVerify(true, "ttwid=123"));
        assertTrue(LoginActivity.shouldStartVerify(true, "ttwid=123; sessionid=abc"));
    }
}
