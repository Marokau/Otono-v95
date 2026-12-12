package kinoko.script.party;

import kinoko.provider.MapProvider;
import kinoko.provider.NpcProvider;
import kinoko.provider.ReactorProvider;
import kinoko.script.common.ScriptManager;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.Field;
import kinoko.world.field.WeatherEffect;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static kinoko.script.party.EllinForestPQ.*;

class EllinStageBannerTest {
    @Test void allNativeBannerMapsHaveAnInstructionAndOnlyObservedStagesShowClear() {
        MapProvider.initialize();
        for (int id : new int[]{ENTRANCE, 930000010, STAGE_ONE, STAGE_TWO, MAZE, CAPTURE, JUMP, BOSS}) {
            assertEquals("party6weatherMsg", MapProvider.getMapInfo(id).orElseThrow().getOnFirstUserEnter());
            assertFalse(stageBanner(id).isBlank());
        }
        assertNull(stageBanner(REWARD));
        assertNull(stageBanner(RECOVERY));
        for (int id : new int[]{STAGE_ONE,STAGE_TWO,MAZE,CAPTURE}) assertTrue(hasScreenClear(id));
        for (int id : new int[]{ENTRANCE,JUMP,BOSS,REWARD,RECOVERY}) assertFalse(hasScreenClear(id));
    }

    @Test void nativeHookUsesFairyAssetAndIsScopedToAnActiveEllinInstance() throws Exception {
        MapProvider.initialize();NpcProvider.initialize();ReactorProvider.initialize();
        var instance = new Instance(30, LOBBY, null, Instant.now().plusSeconds(60));
        var storage = InstanceFieldStorage.from(instance, List.of(MapProvider.getMapInfo(STAGE_TWO).orElseThrow()));
        instance.setFieldStorage(storage);
        var field = storage.getFieldById(STAGE_TWO).orElseThrow();
        var user = EllinForestPQTest.fixtureUser(field);
        var property=Field.class.getDeclaredField("weatherEffect");property.setAccessible(true);
        var manager = (ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),
                new Class<?>[]{ScriptManager.class},(proxy,method,args)->switch(method.getName()) {
            case "getField" -> field;
            case "getUser" -> user;
            case "getFieldId" -> STAGE_TWO;
            default -> throw new AssertionError(method);
        });
        try {
            stageWeather(manager);
            assertNull(property.get(field));
            instance.setVariable("ellin_preview","1");instance.setVariable("ellin_party","7");
            stageWeather(manager);
            var effect=(WeatherEffect)property.get(field);
            assertNotNull(effect);
            assertEquals(5120023,effect.getItemId());
            assertTrue(effect.getMessage().contains("Diluted Poison"));
        } finally { storage.clear(); }
    }
}
