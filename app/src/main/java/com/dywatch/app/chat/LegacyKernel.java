package com.dywatch.app.chat;

/**
 * 系统 WebView 内核版本检测与私信通道分级状态提示（纯 Java，支持 JVM 单测）。
 *
 * 抖音网页版私信微前端依赖 Chromium 92+ 语法；本类用于判定本机内核版本、
 * 在首屏等待预算内展示进度提示，并在超时后区分网络、登录态、内核与页面结构原因。
 */
public final class LegacyKernel {

    /** 抖音网页版私信微前端所需最低 Chromium 主版本号 */
    public static final int MIN_CHROME_FOR_IM = 92;

    /** 首屏等待预算（毫秒）：预算内仅报加载进度，不输出终态失败结论 */
    public static final long FIRST_LOAD_BUDGET_MS = 180_000L;

    /** 原生接口确认 0 个会话时的统一空态文案 */
    public static final String EMPTY_TEXT = "暂无会话（0 个）";

    private LegacyKernel() {}

    /** 内核版本摘要（解析失败时 major = -1） */
    public static final class Kernel {
        public final int major;
        public final String raw;
        public final String pkg;

        public Kernel(int major, String raw, String pkg) {
            this.major = major;
            this.raw = raw == null ? "" : raw;
            this.pkg = pkg == null ? "" : pkg;
        }

        public boolean known() {
            return major > 0;
        }

        public boolean supportsIm() {
            return known() && major >= MIN_CHROME_FOR_IM;
        }
    }

    /** 解析 WebView 版本串的主版本号（如 "83.0.4103.120" -> 83），无法解析时返回 -1 */
    public static int parseMajor(String versionName) {
        if (versionName == null) return -1;
        String s = versionName.trim();
        if (s.isEmpty()) return -1;
        int i = 0;
        while (i < s.length() && (s.charAt(i) < '0' || s.charAt(i) > '9')) i++;
        int start = i;
        while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
        if (i == start) return -1;
        try {
            return Integer.parseInt(s.substring(start, i));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static Kernel from(String versionName, String pkg) {
        return new Kernel(parseMajor(versionName), versionName, pkg);
    }

    /** 内核偏旧时的提示文案（内核满足要求时返回空串） */
    public static String kernelHint(Kernel k) {
        if (k == null) return "无法确认网页内核版本，私信页可能很慢；可继续等待或稍后再来";
        if (!k.known()) return "网页内核版本未知（" + k.raw + "），私信页可能很慢；可继续等待或稍后再来";
        if (k.supportsIm()) return "";
        return "本机网页内核偏旧（Chromium " + k.major + "），私信页加载很慢；可继续等待或稍后再来";
    }

    /** 同 {@link #kernelHint(Kernel)}，附带已等待秒数 */
    public static String kernelHint(Kernel k, long elapsedMs) {
        String base = kernelHint(k);
        if (base.isEmpty() || elapsedMs <= 0) return base;
        return base.replace("；可继续等待或稍后再来",
                "（已等 " + (elapsedMs / 1000) + "s）；可继续等待或稍后再来");
    }

    /** 会话列表超时后按登录态、页面就绪、语法补丁与内核版本输出分级诊断文案 */
    public static String stuckHint(Kernel k, boolean authed, boolean pageOk, int retries,
                                   boolean patched) {
        if (!authed) {
            return "卡在「登录态」：未确认已登录，私信页不会返回数据（请回主屏重新登录）";
        }
        if (!pageOk) {
            return "卡在「页面加载」：私信页还没就绪（已重试 " + retries + " 次）";
        }
        if (patched) {
            return "卡在「会话数据」：私信页已能加载（语法补丁生效），但没抓到会话"
                    + "（已重试 " + retries + " 次）";
        }
        if (k != null && k.known() && !k.supportsIm()) {
            return "卡在「网页内核」：本机 Chromium " + k.major + " 太旧（需 "
                    + MIN_CHROME_FOR_IM + "+），私信页脚本解析失败";
        }
        return "卡在「会话数据」：页面已就绪但没抓到会话（已重试 " + retries
                + " 次），可能是页面结构变了";
    }

    public static String stuckHint(Kernel k, boolean authed, boolean pageOk, int retries) {
        return stuckHint(k, authed, pageOk, retries, false);
    }

    public static boolean isKernelDeadEnd(Kernel k, int retries) {
        return isKernelDeadEnd(k, retries, false);
    }

    /** 语法补丁已生效时不归咎于内核；未生效且内核低于最低版本要求时返回 true */
    public static boolean isKernelDeadEnd(Kernel k, int retries, boolean patched) {
        if (patched) return false;
        return k != null && k.known() && !k.supportsIm() && retries >= 2;
    }

    public static boolean stillLoading(long elapsedMs) {
        return elapsedMs < FIRST_LOAD_BUDGET_MS;
    }

    public static String progressHint(boolean engineReady, int attempts) {
        return progressHint(engineReady, attempts, -1);
    }

    /** 加载中的中性进度文案，避免在等待期内输出否定性失败提示 */
    public static String progressHint(boolean engineReady, int attempts, long elapsedMs) {
        String base;
        if (!engineReady) {
            base = "正在启动通道…（首次打开较慢，请稍等）";
        } else if (attempts <= 1) {
            base = "正在拉取会话…";
        } else {
            base = "正在拉取会话…（抖音私信页较慢，已重试 " + attempts + " 次）";
        }
        if (elapsedMs >= 1000) {
            base = base + "已等 " + (elapsedMs / 1000) + "s";
        }
        return base;
    }

    public static Hint decideHint(Kernel k, boolean authed, boolean pageOk, int retries,
                                  boolean patched, long waitedMs) {
        return decideHint(k, authed, pageOk, retries, patched, waitedMs, true, false);
    }

    public static Hint decideHint(Kernel k, boolean authed, boolean pageOk, int retries,
                                  boolean patched, long waitedMs, boolean networkUp) {
        return decideHint(k, authed, pageOk, retries, patched, waitedMs, networkUp, false);
    }

    /**
     * 统一决定当前提示状态与文案（供渲染回调与定时心跳共用）。
     * 优先级：已确认空列表 > 首屏等待预算 > 网络不可用 > 内核不足 > 分级诊断。
     */
    public static Hint decideHint(Kernel k, boolean authed, boolean pageOk, int retries,
                                  boolean patched, long waitedMs, boolean networkUp,
                                  boolean listConfirmedEmpty) {
        if (listConfirmedEmpty) return emptyHint();
        int attempts = Math.max(1, retries + 1);
        if (stillLoading(waitedMs)) {
            if (!networkUp) {
                return new Hint(true, "正在等待网络…（已等 " + (waitedMs / 1000) + "s）");
            }
            return new Hint(true, progressHint(pageOk, attempts, waitedMs));
        }
        if (!networkUp) {
            return new Hint(false, "网络未连接：连上网络后会自动继续（已等 "
                    + (waitedMs / 1000) + "s）");
        }
        if (isKernelDeadEnd(k, retries, patched)) {
            return new Hint(false, kernelHint(k, waitedMs));
        }
        return new Hint(false, stuckHint(k, authed, pageOk, attempts, patched));
    }

    public static Hint emptyHint() {
        return new Hint(false, EMPTY_TEXT);
    }

    public static final class Hint {
        public final boolean loading;
        public final String text;

        Hint(boolean loading, String text) {
            this.loading = loading;
            this.text = text == null ? "" : text;
        }

        @Override
        public String toString() {
            return (loading ? "loading: " : "terminal: ") + text;
        }
    }
}
