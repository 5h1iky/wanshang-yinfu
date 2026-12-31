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
        assertFalse(LoginActivity.shouldStartVerify(true, "sessionid=; ttwid=123"));
        assertFalse(LoginActivity.shouldStartVerify(true, "sessionid_ss=abc"));
        assertTrue(LoginActivity.shouldStartVerify(true, "ttwid=123; sessionid=abc"));
    }

    @Test
    public void loginActivity_runsFitQrOnLoginPageUntilSessionOrVerifyStarts() {
        assertFalse(LoginActivity.shouldRunFitQr(false, false, "ttwid=123"));
        assertTrue(LoginActivity.shouldRunFitQr(true, false, null));
        assertTrue(LoginActivity.shouldRunFitQr(true, false, "ttwid=123; sessionid="));
        assertFalse(LoginActivity.shouldRunFitQr(true, true, "ttwid=123"));
        assertFalse(LoginActivity.shouldRunFitQr(true, false, "ttwid=123; sessionid=abc"));
    }

    @Test
    public void loginActivity_fitQrJsTargetsDouyinQrCodeAndAvoidsSelfMatch() {
        String fitJs = LoginActivity.buildFitQrJs("tok123");
        assertTrue(fitJs.contains("dywatch-qr-wrap"));
        assertTrue(fitJs.contains("aria-label*=\"二维码\""));
        assertTrue(fitJs.contains("data:image/"));
        assertTrue(fitJs.contains("uc-second-verify"));
        assertTrue(fitJs.contains("douyin_login_comp_scan_code_avatar_desc_id"));
        assertTrue(fitJs.contains("tok=\"tok123\""));

        // 使用内置 Rhino 引擎校验生成脚本为合法 ES5 语法，避免拼串转义笔误导致静默失效
        org.mozilla.javascript.Context cx = org.mozilla.javascript.Context.enter();
        try {
            cx.setOptimizationLevel(-1);
            cx.compileString(fitJs, "fit_qr.js", 1, null);
            cx.compileString(LoginActivity.buildVerifyJs("tok456"), "verify.js", 1, null);
        } finally {
            org.mozilla.javascript.Context.exit();
        }
    }
}
