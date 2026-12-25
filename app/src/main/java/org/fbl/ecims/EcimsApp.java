package org.fbl.ecims;

import android.app.Application;

import org.fbl.ecims.data.AppSettings;

/** 应用入口：启动时应用设置里的明暗主题。 */
public class EcimsApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        AppSettings.applyNightMode(this);
    }
}
