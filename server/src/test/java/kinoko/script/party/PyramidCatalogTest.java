package kinoko.script.party;

import kinoko.provider.MapProvider;
import kinoko.provider.NpcProvider;
import kinoko.provider.map.FieldType;
import kinoko.provider.wz.WzImage;
import kinoko.provider.wz.WzPackage;
import kinoko.provider.wz.serialize.WzProperty;
import kinoko.server.ServerConfig;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PyramidCatalogTest {
    @BeforeAll static void load() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY,"Map.wz")));
        MapProvider.initialize();NpcProvider.initialize();
    }

    @Test void everyNativeDifficultyHasFiveDifferentStagesAcrossTwoAssetFamilies() {
        var ids=new HashSet<Integer>();
        for(var family:PyramidCatalog.Family.values())for(var mode:PyramidCatalog.Mode.values()){
            var stages=PyramidCatalog.stages(family,mode);
            assertEquals(5,stages.size());
            for(int i=0;i<stages.size();i++){
                int id=stages.get(i);
                assertTrue(ids.add(id));
                var map=MapProvider.getMapInfo(id).orElseThrow();
                assertEquals(FieldType.MASSACRE,map.getFieldType());
                assertEquals(PyramidCatalog.resultMap(mode),map.getReturnMap());
                assertEquals("killing_MapSetting",map.getOnFirstUserEnter());
                if(i==0)assertEquals("Massacre_first",map.getOnUserEnter());
            }
        }
        assertEquals(40,ids.size());
        assertEquals(FieldType.MASSACRE_RESULT,MapProvider.getMapInfo(PyramidCatalog.RESULT).orElseThrow().getFieldType());
        assertNotEquals(PyramidCatalog.RESULT,PyramidCatalog.BONUS);
        assertEquals("dooat",NpcProvider.getNpcTemplate(PyramidCatalog.DUARTE).orElseThrow().getScript());
    }

    @Test void nativeGaugeAndMonsterTimingMatchAllFortyStageMaps() throws Exception {
        try(var wz=WzPackage.from(Path.of(ServerConfig.WZ_DIRECTORY,"Map.wz"))){
            for(var family:PyramidCatalog.Family.values())for(var mode:PyramidCatalog.Mode.values()){
                var expected=PyramidCatalog.gauge(family,mode);
                for(int id:PyramidCatalog.stages(family,mode)){
                    var img=(WzImage)wz.getItem("Map/Map9/"+id+".img");
                    var gauge=(WzProperty)img.getItem("mobMassacre/gauge");
                    var info=(WzProperty)img.getItem("info");
                    assertEquals(expected.capacity(), ((Number)gauge.get("total")).intValue(), ""+id);
                    assertEquals(expected.decrease(), ((Number)gauge.get("decrease")).intValue(), ""+id);
                    assertEquals(expected.hitAdd(), ((Number)gauge.get("hitAdd")).intValue(), ""+id);
                    assertEquals(expected.coolAdd(), ((Number)gauge.get("coolAdd")).intValue(), ""+id);
                    assertEquals(expected.missSub(), ((Number)gauge.get("missSub")).intValue(), ""+id);
                    assertEquals(PyramidCatalog.MOB_CAPACITY, ((Number)info.get("fixedMobCapacity")).intValue());
                    assertEquals(PyramidCatalog.RESPAWN_SECONDS*1000, ((Number)info.get("createMobInterval")).intValue());
                }
                var result=MapProvider.getMapInfo(PyramidCatalog.resultMap(mode)).orElseThrow();
                assertEquals(FieldType.MASSACRE_RESULT,result.getFieldType());
                assertEquals("Massacre_result",result.getOnUserEnter());
                assertTrue(MapProvider.getMapInfo(PyramidCatalog.bonusLobby(mode)).isPresent());
                var bonus=MapProvider.getMapInfo(PyramidCatalog.bonusArena(mode)).orElseThrow();
                assertEquals("killing_BonusSetting",bonus.getOnFirstUserEnter());
            }
        }
    }

    @Test void onlyPeriodConfirmedModesAndTimersAreModeled() {
        assertTrue(PyramidCatalog.accepts(PyramidCatalog.Mode.EASY,List.of(40,60)));
        assertFalse(PyramidCatalog.accepts(PyramidCatalog.Mode.HARD,List.of(50)));
        assertTrue(PyramidCatalog.accepts(PyramidCatalog.Mode.HELL,List.of(61,200)));
        assertFalse(PyramidCatalog.accepts(PyramidCatalog.Mode.EASY,List.of(40,40,40,40,40)));
        assertEquals(120,PyramidCatalog.stageSeconds(1).orElseThrow());
        assertEquals(180,PyramidCatalog.stageSeconds(4).orElseThrow());
        assertTrue(PyramidCatalog.stageSeconds(5).isEmpty(),"do not invent undocumented stage timing");
    }
}
