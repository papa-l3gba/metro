package com.ludwig.metrostart;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads standard launcher icon packs (the appfilter.xml format most packs on the Play Store use). */
final class IconPack {

    static final String[] ACTIONS = {
            "org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.gau.go.launcherex.theme",
            "com.teslacoilsw.launcher.THEME", "com.fede.launcher.THEME_ICONPACK",
            "ch.deletescape.lawnchair.ICONPACK", "com.anddoes.launcher.THEME"
    };

    /** Installed icon packs: package name to label. */
    static Map<String, String> installed(PackageManager pm) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String a : ACTIONS) {
            try {
                for (ResolveInfo ri : pm.queryIntentActivities(new Intent(a), 0)) {
                    String pkg = ri.activityInfo.packageName;
                    if (!out.containsKey(pkg)) out.put(pkg, String.valueOf(ri.loadLabel(pm)));
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    final String pkg;
    final Resources res;
    final Map<String, String> map = new HashMap<>(); // "pkg/cls" -> drawable name
    final Map<String, String> byPkg = new HashMap<>(); // "pkg" -> first drawable listed for that app

    private IconPack(String pkg, Resources res) {
        this.pkg = pkg;
        this.res = res;
    }

    static IconPack load(PackageManager pm, String pkg) {
        try {
            Resources r = pm.getResourcesForApplication(pkg);
            IconPack p = new IconPack(pkg, r);
            XmlPullParser x = null;
            int id = r.getIdentifier("appfilter", "xml", pkg);
            if (id != 0) {
                x = r.getXml(id);
            } else {
                try {
                    InputStream in = r.getAssets().open("appfilter.xml");
                    x = XmlPullParserFactory.newInstance().newPullParser();
                    x.setInput(in, "utf-8");
                } catch (Exception ignored) {
                }
            }
            if (x == null) return null;
            for (int ev = x.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = x.next()) {
                if (ev != XmlPullParser.START_TAG || !"item".equals(x.getName())) continue;
                String comp = x.getAttributeValue(null, "component");
                String draw = x.getAttributeValue(null, "drawable");
                if (comp == null || draw == null) continue;
                int a = comp.indexOf('{'), b = comp.indexOf('}');
                if (a < 0 || b <= a) continue;
                String cn = comp.substring(a + 1, b);
                if (!p.map.containsKey(cn)) p.map.put(cn, draw);
                int sl = cn.indexOf('/');
                if (sl > 0 && !p.byPkg.containsKey(cn.substring(0, sl))) p.byPkg.put(cn.substring(0, sl), draw);
            }
            return p;
        } catch (Exception e) {
            return null;
        }
    }

    /** Drawable resource name in this pack for "pkg/cls", or null when unthemed. */
    String drawableNameFor(String pkgName, String cls) {
        String name = map.get(pkgName + "/" + cls);
        if (name == null && cls.startsWith(pkgName)) name = map.get(pkgName + "/" + cls.substring(pkgName.length()));
        if (name == null) name = byPkg.get(pkgName); // same app, launcher activity renamed since the pack was made
        return name;
    }

    /** The pack's icon for "pkg/cls", or null when the pack doesn't theme that app. */
    Drawable icon(String pkgName, String cls) {
        String name = drawableNameFor(pkgName, cls);
        if (name == null) return null;
        try {
            int id = res.getIdentifier(name, "drawable", pkg);
            if (id == 0) id = res.getIdentifier(name, "mipmap", pkg);
            return id == 0 ? null : res.getDrawable(id, null);
        } catch (Exception e) {
            return null;
        }
    }

    static List<String> keys(Map<String, String> m) {
        return new ArrayList<>(m.keySet());
    }
}
