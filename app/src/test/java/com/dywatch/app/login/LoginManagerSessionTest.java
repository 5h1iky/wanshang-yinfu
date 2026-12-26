package com.dywatch.app.login;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LoginManagerSessionTest {

    @Test
    public void detectsExplicitSessionExpiryOnly() {
        assertTrue(LoginManager.isSessionExpiredMessage("登录状态已失效，请重新扫码登录"));
        assertTrue(LoginManager.isSessionExpiredMessage("登录已失效，请重新登录"));
        assertTrue(LoginManager.isSessionExpiredMessage("会话无效(status_code=8)，请重新扫码登录"));
        assertTrue(LoginManager.isSessionExpiredMessage("unexepcted session length"));
        assertTrue(LoginManager.isSessionExpiredMessage("UNEXPECTED SESSION LENGTH"));

        assertFalse(LoginManager.isSessionExpiredMessage("网络超时，请稍后重试"));
        assertFalse(LoginManager.isSessionExpiredMessage("接口暂时不可用"));
        assertFalse(LoginManager.isSessionExpiredMessage(""));
        assertFalse(LoginManager.isSessionExpiredMessage(null));
    }
}
