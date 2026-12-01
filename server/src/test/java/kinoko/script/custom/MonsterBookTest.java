package kinoko.script.custom;

import kinoko.provider.*;
import kinoko.provider.reward.Reward;
import kinoko.provider.wz.WzPackage;
import kinoko.provider.wz.serialize.WzCanvas;
import kinoko.script.common.ScriptManager;
import java.lang.reflect.Proxy;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class MonsterBookTest {
    @BeforeAll static void providers() {
        MobProvider.initialize();ItemProvider.initialize();StringProvider.initialize();QuestProvider.initialize();RewardProvider.initialize();
    }
    @Test void exactIdAndCaseInsensitiveNameSearchDisambiguateTemplates() {
        assertEquals(List.of(100100),MonsterBook.search("100100"));
        assertEquals(MonsterBook.search("snail"),MonsterBook.search("SNAIL"));
        assertTrue(MonsterBook.search("snail").contains(100100));
        assertTrue(MonsterBook.search("9999999999999999999999").isEmpty());
        assertTrue(MonsterBook.search("noSuchMonster_abc").isEmpty());
        assertTrue(MonsterBook.search(" ").isEmpty());
    }
    @Test void linkedMonsterPreviewResolvesToARealCanvas() throws Exception {
        for(int id:List.of(100100,9300000,9300045)) {
            String path=MonsterBook.spritePath(id);
            assertFalse(path.isEmpty(),"Preview for "+id);
            try(var wz=WzPackage.from(MobProvider.MOB_WZ)) {
                assertInstanceOf(WzCanvas.class,wz.getDirectory().getItem(path.substring("Mob/".length())));
            }
            assertTrue(MonsterBook.details(id).contains("Monster ID: "+id));
        }
    }
    @Test void mesosAlwaysUseTheSmallGroundCoinRegardlessOfAmount() throws Exception {
        try(var wz=WzPackage.from(ItemProvider.ITEM_WZ)) {
            assertInstanceOf(WzCanvas.class,wz.getDirectory().getItem("Special/0900.img/09000000/iconRaw/0"));
        }
        for(int amount:List.of(1,100,10000))assertTrue(MonsterBook.dropLine(new Reward(0,amount,amount,1,0,0)).startsWith("#fItem/Special/0900.img/09000000/iconRaw/0# Mesos"));
    }
    @Test void dropDisplayRetainsQuestMapQuantityAndProbabilityRestrictions() {
        String line=MonsterBook.dropLine(new Reward(4032620,1,2,0.125,2357,103000000));
        assertTrue(line.contains("#i4032620#"));assertTrue(line.contains("4032620"));assertTrue(line.contains("x1-2"));assertTrue(line.contains("12.5000%"));
        assertTrue(line.contains("Requires active quest 2357"));assertTrue(line.contains("103000000"));
        assertTrue(MonsterBook.dropLine(new Reward(0,1,5,0.6,0,0)).contains("#fItem/Special/0900.img/09000000/iconRaw/0# Mesos"));
    }
    @Test void everyConfiguredDropFitsOnOneScrollableDialogue() throws Exception {
        try(var paths=java.nio.file.Files.list(RewardProvider.REWARD_DATA)) {
            for(var path:paths.filter(p->p.getFileName().toString().matches("[0-9]+\\.yaml")).toList()) {
                int id=Integer.parseInt(path.getFileName().toString().replace(".yaml",""));
                String page=MonsterBook.dropPage(id);
                var rewards=RewardProvider.getMobRewards(id);
                for(Reward reward:rewards)assertTrue(page.contains(MonsterBook.dropLine(reward)),"Missing drop for "+id);
                assertTrue(page.getBytes(java.nio.charset.Charset.forName("MS949")).length<60000,"Dialogue too large for "+id);
                assertFalse(page.contains("Next page"));
            }
        }
    }
    private static class Finished extends RuntimeException {}
    @Test void menuSearchDetailsDropsAndBackNavigationStayReadOnly() {
        var steps=new ArrayDeque<Integer>(List.of(1,100100,0,-3,-3,-3));
        var screens=new ArrayList<String>();
        ScriptManager sm=(ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),new Class<?>[]{ScriptManager.class},(proxy,m,args)->{
            if(m.getName().equals("askText"))return "100100";
            if(m.getName().equals("askMenu")) {
                screens.add((String)args[0]);
                if(steps.isEmpty())throw new Finished();
                int choice=steps.removeFirst();
                assertTrue(((Map<?,?>)args[1]).containsKey(choice));return choice;
            }
            throw new AssertionError("Unexpected operation: "+m.getName());
        });
        assertThrows(Finished.class,()->MonsterBook.open(sm));
        assertTrue(screens.stream().anyMatch(s->s.contains("Monster ID: 100100")));
        assertTrue(screens.stream().anyMatch(s->s.contains("Server-configured drops")&&s.contains("Base chance")));
    }
}
