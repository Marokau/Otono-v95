package kinoko.script.party;

import kinoko.provider.MapProvider;
import kinoko.provider.ItemProvider;
import kinoko.provider.StringProvider;
import kinoko.provider.MobProvider;
import kinoko.provider.NpcProvider;
import kinoko.provider.map.FieldOption;
import kinoko.provider.map.FieldType;
import kinoko.server.ServerConfig;
import kinoko.provider.wz.WzPackage;
import kinoko.provider.wz.serialize.WzProperty;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class DojoCatalogTest {
    @BeforeAll static void load() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY,"Map.wz")));
        MapProvider.initialize();MobProvider.initialize();NpcProvider.initialize();ItemProvider.initialize();StringProvider.initialize();
    }
    @Test void allThirtyEightFloorsExistInBothModesAndMatchTheSixRestStops() {
        assertEquals(38,DojoCatalog.FLOORS.size());
        assertEquals(List.of(6,12,18,24,30,36),DojoCatalog.FLOORS.stream().filter(DojoCatalog.Floor::resting)
                .map(DojoCatalog.Floor::floor).toList());
        var bosses=DojoCatalog.FLOORS.stream().filter(f->!f.resting()).map(DojoCatalog.Floor::bossTemplate).toList();
        assertEquals(IntStream.rangeClosed(9300184,9300215).boxed().toList(),bosses);
        for(var floor:DojoCatalog.FLOORS) {
            if(!floor.resting()) assertTrue(MobProvider.getMobTemplate(floor.bossTemplate()).isPresent());
            for(boolean solo:new boolean[]{true,false}) {
                var map=MapProvider.getMapInfo(floor.map(solo)).orElseThrow();
                assertEquals(floor.resting()?FieldType.DEFAULT:FieldType.DOJANG,map.getFieldType());
                assertEquals(DojoCatalog.EXIT,map.getForcedReturn());
                assertTrue(map.getFieldOptions().contains(FieldOption.STATCHANGEITEMCONSUMELIMIT));
                assertTrue(map.getPortalInfos().stream().anyMatch(p->"dojang_next".equals(p.getScript())));
                assertEquals(!floor.resting(),map.getPortalInfos().stream().anyMatch(p->"dojang_up".equals(p.getScript())));
            }
        }
    }

    @Test void pointAndPartyRulesDistinguishSoloFromParty() {
        assertFalse(DojoCatalog.eligible(List.of(24),true));assertTrue(DojoCatalog.eligible(List.of(25),true));
        assertFalse(DojoCatalog.eligible(List.of(30),false));
        assertFalse(DojoCatalog.eligible(List.of(25,55),false));
        assertTrue(DojoCatalog.eligible(List.of(25,43,55),false));assertFalse(DojoCatalog.eligible(List.of(25,43,56),false));
        assertEquals(2,DojoCatalog.FLOORS.getFirst().points(true));
        assertEquals(1,DojoCatalog.FLOORS.getFirst().points(false));
        var beforeMuGong=DojoCatalog.FLOORS.get(36);
        assertEquals(8,beforeMuGong.points(true));
        assertEquals(7,beforeMuGong.points(false));
        assertEquals(0,DojoCatalog.FLOORS.getLast().points(true));
        assertEquals(0,DojoCatalog.FLOORS.getLast().points(false));
        assertEquals(900,DojoCatalog.FLOORS.getLast().roundLimit().getSeconds());
        var lobby=MapProvider.getMapInfo(DojoCatalog.HALL).orElseThrow();
        assertTrue(lobby.getLifeInfos().stream().anyMatch(l->l.getTemplateId()==DojoCatalog.SO_GONG));
        assertEquals("dojang_enter",NpcProvider.getNpcTemplate(DojoCatalog.SO_GONG).orElseThrow().getScript());
    }
    @Test void nativeGaugeSkillParametersMatchAcrossAllFiveClassFamilies() throws Exception {
        try(var wz=WzPackage.from(Path.of(ServerConfig.WZ_DIRECTORY,"Skill.wz"))){
            for(var family:Map.of("000",0,"1000",10000000,"2000",20000000,"2001",20010000,"3000",30000000).entrySet()){
                var rain=dojoSkillLevel(wz,family,1009);
                var invincible=dojoSkillLevel(wz,family,1010);
                var explosion=dojoSkillLevel(wz,family,1011);
                assertEquals(100,((Number)rain.get("damagepc")).intValue());
                assertEquals(30,((Number)rain.get("mobCount")).intValue());
                assertEquals(30,((Number)invincible.get("time")).intValue());
                assertEquals(1,((Number)invincible.get("x")).intValue());
                assertEquals(30,((Number)explosion.get("time")).intValue());
                assertEquals(200,((Number)explosion.get("x")).intValue());
            }
        }
    }

    private WzProperty dojoSkillLevel(WzPackage wz,Map.Entry<String,Integer> family,int skill) throws Exception {
        var path=family.getKey()+".img/skill/"+String.format("%07d",family.getValue()+skill)+"/level/1";
        return assertInstanceOf(WzProperty.class,wz.getItem(path),path);
    }

    @Test void publishedBeltThresholdsMapToTheFiveNativeItemsWithoutAwardingThem() {
        assertEquals(List.of(200,1800,4000,9200,17000),DojoCatalog.BELTS.stream().map(DojoCatalog.Belt::requiredPoints).toList());
        assertEquals(List.of("White Belt","Yellow Belt","Blue Belt","Red Belt","Black Belt"),
                DojoCatalog.BELTS.stream().map(b->StringProvider.getItemName(b.itemId())).toList());
        for(var belt:DojoCatalog.BELTS) assertTrue(ItemProvider.getItemInfo(belt.itemId()).isPresent());
    }
}
