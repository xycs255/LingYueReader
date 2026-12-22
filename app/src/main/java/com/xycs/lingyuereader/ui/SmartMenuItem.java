package com.xycs.lingyuereader.ui;

import android.app.RemoteAction;
import android.os.Build;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuComponent;
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuTextClassificationItem;
import java.util.List;

/**
 * 选字菜单里系统认出来的那几项（网址、电话、地址）：点了该交给哪个 App。
 * 这个类在 Compose 里只对 Kotlin 藏着，所以用 Java 读；库升级后没有了，这里会编译不过，不会悄悄少掉一项。
 */
final class SmartMenuItem {
    private SmartMenuItem() {}

    @Nullable
    @RequiresApi(Build.VERSION_CODES.P)
    static RemoteAction actionOf(TextContextMenuComponent item) {
        if (!(item instanceof TextContextMenuTextClassificationItem)) return null;
        TextContextMenuTextClassificationItem smart = (TextContextMenuTextClassificationItem) item;
        List<RemoteAction> actions = smart.getTextClassification().getActions();
        return smart.getIndex() >= 0 && smart.getIndex() < actions.size() ? actions.get(smart.getIndex()) : null;
    }
}
