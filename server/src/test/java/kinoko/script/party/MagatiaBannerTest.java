package kinoko.script.party;

import kinoko.provider.wz.WzPackage;
import kinoko.provider.wz.serialize.WzProperty;
import java.nio.file.Path;
import java.util.List;

class MagatiaBannerTest {
    public static void main(String[] args) throws Exception {
        var root = Path.of(args[0]);
        try (var maps = WzPackage.from(root.resolve("Map.wz"));
             var strings = WzPackage.from(root.resolve("String.wz"))) {
            for (int base : new int[]{926100000, 926110000}) {
                boolean romeo = base == 926100000;
                int art = MagatiaPQ.stageBannerPortrait(base);
                var cash = (WzProperty) strings.getItem("Cash.img/" + art);
                check(cash.getItems().get("desc").equals(romeo ? "Brady" : "Brittany"), "route asset");
                for (int offset : List.of(0, 1, 100, 200, 300, 301, 302, 303, 304)) {
                    var info = (WzProperty) maps.getItem("Map/Map9/" + (base + offset) + ".img/info");
                    check(info.getItems().get("onFirstUserEnter").equals(romeo ? "StageMsg_romio" : "StageMsg_juliet"), "v95 hook");
                    check(MagatiaPQ.stageBannerText(base, base + offset) != null, "native stage " + offset);
                }
                check(MagatiaPQ.stageBannerText(base, base + 203).contains("Yulete"), "office");
                check(MagatiaPQ.stageBannerText(base, base + 401).contains(romeo ? "protect Juliet" : "protect Romeo"), "boss");
                check(MagatiaPQ.stageBannerText(base, base + 500) == null, "no banner in results");
            }
            check(MagatiaPQ.stageBannerText(0, 0) == null, "outside route");
        }
        System.out.println("PASS: both routes, nine native hooks per route, matching assets, and office/boss text");
    }

    private static void check(boolean value, String what) {
        if (!value) throw new AssertionError(what);
    }
}