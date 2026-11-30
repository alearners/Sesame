package io.github.aoguai.sesameag.data

import io.github.aoguai.sesameag.BuildConfig

/**
 * 类实用工具类。
 * 提供了一些常量，这些常量代表了项目中使用的一些关键类的完整名称。
 */
object General {
    /**
     * 目标应用客户端的包名。
     */
    const val PACKAGE_NAME: String = "com.eg.android.AlipayGphone"

    /**
     * 当前使用的服务类名。
     */
    const val CURRENT_USING_SERVICE: String = "com.alipay.dexaop.power.RuntimePowerService"

    /**
     * 当前使用的活动（Activity）类名。
     */
    const val CURRENT_USING_ACTIVITY: String = "com.eg.android.AlipayGphone.AlipayLogin"

    const val CURRENT_USING_SCHEME_ACTIVITY = "com.alipay.mobile.framework.service.common.SchemeStartActivity"

    /**
     * JSON对象的类名。
     */
    const val JSON_OBJECT_NAME: String = "com.alibaba.fastjson.JSONObject"

    /**
     * H5页面的类名。
     */
    const val H5PAGE_NAME: String = "com.alipay.mobile.h5container.api.H5Page"
    /** 模块自身的安装包名：跟随 applicationId 变化，不能硬编码，否则包名校验会误判。 */
    val MODULE_PACKAGE_NAME: String = BuildConfig.APPLICATION_ID

    /** 模块代码的命名空间：类名/组件名与 applicationId 无关。 */
    const val MODULE_CLASS_PREFIX: String = "io.github.aoguai.sesameag"

    const val MODULE_PACKAGE_UI_ICON : String = "$MODULE_CLASS_PREFIX.ui.MainActivityAlias"

    const val PROJECT_HOMEPAGE_URL: String = "https://github.com/Sesame-AG/Sesame-AG"
}

