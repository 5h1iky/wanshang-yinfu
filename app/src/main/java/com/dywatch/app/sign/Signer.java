package com.dywatch.app.sign;

// 基于 Mozilla Rhino 的本地 a_bogus 签名器（执行 assets/sign/ 下的算法脚本，Apache-2.0）。
// 纯 Java 无 Android 依赖，签名对象必须为最终发送的原始 query 字符串。

import org.mozilla.javascript.Context;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.Scriptable;

import java.util.List;

public final class Signer {

    /** 浏览器环境打桩（为签名算法提供标准桌面端 window/navigator/screen 字段） */
    private static final String ENV_PRELUDE =
            "var window = this; var self = this;\n"
                    + "var console = { log: function(){}, info: function(){}, warn: function(){}, error: function(){} };\n"
                    + "var navigator = { userAgent: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                    + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36', "
                    + "platform: 'Win32' };\n"
                    + "var innerWidth = 2048; var innerHeight = 960;\n"
                    + "var outerWidth = 2554; var outerHeight = 1386;\n"
                    + "var screen = { availWidth: 2560, availHeight: 1392, width: 2560, height: 1440 };\n"
                    + "var __dywatchMagic = 14;\n";

    private final Scriptable scope;

    public Signer(List<String> jsSources) {
        Context cx = Context.enter();
        try {
            cx.setOptimizationLevel(-1); // Rhino 在 Android 上必须解释执行
            cx.setLanguageVersion(Context.VERSION_ES6); // 算法 JS 用了 let/解构赋值
            scope = cx.initStandardObjects();
            cx.evaluateString(scope, ENV_PRELUDE, "env", 1, null);
            int i = 0;
            for (String src : jsSources) {
                // 二级评论接口的 a_bogus 使用 [0,1,8]；源实现默认 14。
                // 先参数化，调用时只切回复接口，其他接口仍使用 14。
                src = src.replace("magic = 14;", "magic = __dywatchMagic;");
                cx.evaluateString(scope, src, "sign-" + (i++) + ".js", 1, null);
            }
        } finally {
            Context.exit();
        }
    }

    /** 对原始 query 生成 a_bogus（Rhino scope 非线程安全，需串行化访问） */
    public synchronized String makeABogus(String query) {
        return makeABogusWithMagic(query, 14);
    }

    /** 回复接口专用变体：抖音网页对 comment/list/reply 使用 magic=8 的 a_bogus。 */
    public synchronized String makeABogusWithMagic(String query, int magic) {
        Context cx = Context.enter();
        try {
            cx.setOptimizationLevel(-1);
            cx.setLanguageVersion(Context.VERSION_ES6);
            Object fnObj = scope.get("makeABogus", scope);
            if (!(fnObj instanceof Function)) {
                throw new IllegalStateException("makeABogus 未定义（JS 加载顺序不对？utils→sm3→vm_decode）");
            }
            Function fn = (Function) fnObj;
            scope.put("__dywatchMagic", scope, Integer.valueOf(magic));
            Object ret = fn.call(cx, scope, scope, new Object[] {query, 0});
            return Context.toString(ret);
        } finally {
            Context.exit();
        }
    }
}
