package kinoko.script.custom;

import kinoko.bot.CrewChannel;
import kinoko.provider.MapProvider;
import kinoko.script.common.ScriptManager;
import kinoko.server.node.Client;
import kinoko.world.field.Field;
import kinoko.world.user.CharacterData;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterStat;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class WhereLevelTest {
    @Test void guideTeleportsToLobbyWithoutEnteringThePartyQuest() {
        MapProvider.initialize();
        var field=new Field(null,MapProvider.getMapInfo(103000000).orElseThrow());
        var data=new CharacterData(1);var cs=new CharacterStat();cs.setHp(100);data.setCharacterStat(cs);
        var channel=new CrewChannel(null);var user=new User(new Client(null,channel),data);
        var menus=new AtomicInteger();var destinations=new ArrayList<Integer>();
        ScriptManager sm=(ScriptManager) Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),new Class[]{ScriptManager.class},(proxy,method,args) -> switch(method.getName()) {
            case "getUser" -> user;
            case "getField" -> field;
            case "askMenu" -> { yield menus.getAndIncrement()==1?1:0; }
            case "warp" -> { destinations.add((int)args[0]);yield null; }
            default -> throw new AssertionError("Unexpected guide action: "+method.getName());
        });
        try {
            WhereLevel.guide(sm);
            assertEquals(3,menus.get());assertEquals(List.of(910340700),destinations);
        } finally { field.getFieldEventFuture().cancel(true);channel.finishAndReleaseAll(); }
    }
    @Test void lpqGuideTeleportsOnlyToTheNormalEntrance() {
        MapProvider.initialize();var field=new Field(null,MapProvider.getMapInfo(103000000).orElseThrow());
        var data=new CharacterData(1);var cs=new CharacterStat();cs.setHp(100);data.setCharacterStat(cs);
        var channel=new CrewChannel(null);var user=new User(new Client(null,channel),data);var step=new AtomicInteger();var destinations=new ArrayList<Integer>();
        ScriptManager sm=(ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),new Class[]{ScriptManager.class},(proxy,method,args)->switch(method.getName()){
            case "getUser"->user;case "getField"->field;
            case "askMenu"->{int current=step.getAndIncrement();yield current==1?2:0;}
            case "warp"->{destinations.add((int)args[0]);yield null;}
            default->throw new AssertionError(method.getName());
        });
        try{WhereLevel.guide(sm);assertEquals(List.of(221023300),destinations);assertEquals(3,step.get());}
        finally{field.getFieldEventFuture().cancel(true);channel.finishAndReleaseAll();}
    }    @Test void opqGuideTeleportsOnlyToTheNormalEntrance() {
        MapProvider.initialize();var field=new Field(null,MapProvider.getMapInfo(103000000).orElseThrow());
        var data=new CharacterData(1);var cs=new CharacterStat();cs.setHp(100);data.setCharacterStat(cs);
        var channel=new CrewChannel(null);var user=new User(new Client(null,channel),data);var step=new AtomicInteger();var destinations=new ArrayList<Integer>();
        ScriptManager sm=(ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),new Class[]{ScriptManager.class},(proxy,method,args)->switch(method.getName()){
            case "getUser"->user;case "getField"->field;
            case "askMenu"->{int current=step.getAndIncrement();yield current==1?4:0;}
            case "warp"->{destinations.add((int)args[0]);yield null;}
            default->throw new AssertionError(method.getName());
        });
        try{WhereLevel.guide(sm);assertEquals(List.of(200080101),destinations);assertEquals(3,step.get());}
        finally{field.getFieldEventFuture().cancel(true);channel.finishAndReleaseAll();}
    }

    @Test void mazeGuideUsesTheClockTowerWithoutChangingRegularLpq() {
        MapProvider.initialize();
        var field=new Field(null,MapProvider.getMapInfo(103000000).orElseThrow());
        var data=new CharacterData(1);var cs=new CharacterStat();cs.setHp(100);data.setCharacterStat(cs);
        var channel=new CrewChannel(null);var user=new User(new Client(null,channel),data);
        var step=new AtomicInteger();var destinations=new ArrayList<List<Object>>();
        ScriptManager sm=(ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),new Class[]{ScriptManager.class},(proxy,method,args)->switch(method.getName()){
            case "getUser"->user;case "getField"->field;
            case "askMenu"->{
                int current=step.getAndIncrement();
                if(current==1){
                    var options=(java.util.Map<?,?>)args[1];
                    assertEquals("Ludibrium PQ: Levels 30-200, 3-6 players",options.get(2));
                    assertEquals("Ludibrium Maze PQ: Levels 51-70, 3-6 players",options.get(6));
                    yield 6;
                }
                if(current==2) assertTrue(((String)args[0]).contains("30 tickets"));
                yield 0;
            }
            case "warp"->{destinations.add(java.util.Arrays.asList(args));yield null;}
            default->throw new AssertionError(method.getName());
        });
        try{WhereLevel.guide(sm);assertEquals(List.of(List.of(220000000,"down00")),destinations);assertEquals(3,step.get());}
        finally{field.getFieldEventFuture().cancel(true);channel.finishAndReleaseAll();}
    }

    @Test void lordPirateGuideShowsRulesAndTeleportsOnlyToGuon() {
        MapProvider.initialize();
        var field=new Field(null,MapProvider.getMapInfo(103000000).orElseThrow());
        var data=new CharacterData(1);var cs=new CharacterStat();cs.setHp(100);data.setCharacterStat(cs);
        var channel=new CrewChannel(null);var user=new User(new Client(null,channel),data);
        var step=new AtomicInteger();var destinations=new ArrayList<Integer>();
        ScriptManager sm=(ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),new Class[]{ScriptManager.class},(proxy,method,args)->switch(method.getName()){
            case "getUser"->user;case "getField"->field;
            case "askMenu"->{
                int current=step.getAndIncrement();
                if(current==1){
                    assertEquals("Herb Town / Lord Pirate PQ: Levels 55-100, 3-6 players",((java.util.Map<?,?>)args[1]).get(5));
                    yield 5;
                }
                if(current==2){
                    assertTrue(((String)args[0]).contains("Old Metal Keys"));
                    assertEquals("Teleport to Guon at the pirate ship",((java.util.Map<?,?>)args[1]).get(0));
                }
                yield 0;
            }
            case "warp"->{destinations.add((int)args[0]);yield null;}
            default->throw new AssertionError(method.getName());
        });
        try{WhereLevel.guide(sm);assertEquals(List.of(251010404),destinations);assertEquals(3,step.get());}
        finally{field.getFieldEventFuture().cancel(true);channel.finishAndReleaseAll();}
    }

    @Test void ellinGuideShowsEligibilityAndWarpsOnlyToRegistration() {
        MapProvider.initialize();
        var field=new Field(null,MapProvider.getMapInfo(103000000).orElseThrow());
        var data=new CharacterData(1);var cs=new CharacterStat();cs.setHp(100);data.setCharacterStat(cs);
        var channel=new CrewChannel(null);var user=new User(new Client(null,channel),data);
        var step=new AtomicInteger();var destinations=new ArrayList<Integer>();
        ScriptManager sm=(ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),new Class[]{ScriptManager.class},(proxy,method,args)->switch(method.getName()){
            case "getUser"->user;case "getField"->field;
            case "askMenu"->{
                int current=step.getAndIncrement();
                if(current==1){
                    var options=(java.util.Map<?,?>)args[1];
                    assertEquals("Ellin Forest PQ: Levels 44-55, 4-6 Adventurers",options.get(3));
                    assertEquals("\r\nMain Menu",options.get(10));
                    yield 3;
                }
                if(current==2){
                    String summary=(String)args[0];
                    for(String detail:List.of("44-55","Adventurers only","4-6","30 minutes","Ellin","Hero disguises")){
                        assertTrue(summary.contains(detail),detail);
                    }
                }
                yield 0;
            }
            case "warp"->{destinations.add((int)args[0]);yield null;}
            default->throw new AssertionError(method.getName());
        });
        try{WhereLevel.guide(sm);assertEquals(List.of(300030100),destinations);assertEquals(3,step.get());}
        finally{field.getFieldEventFuture().cancel(true);channel.finishAndReleaseAll();}
    }

    @Test void hpqGuideListsEntryRulesAndTeleportsOnlyToMoonBunnyLobby() {
        MapProvider.initialize();
        var field=new Field(null,MapProvider.getMapInfo(103000000).orElseThrow());
        var data=new CharacterData(1);var cs=new CharacterStat();cs.setHp(100);data.setCharacterStat(cs);
        var channel=new CrewChannel(null);var user=new User(new Client(null,channel),data);
        var step=new AtomicInteger();var destinations=new ArrayList<Integer>();
        ScriptManager sm=(ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),new Class[]{ScriptManager.class},(proxy,method,args)->switch(method.getName()){
            case "getUser"->user;case "getField"->field;
            case "askMenu"->{
                int current=step.getAndIncrement();
                if(current==1){
                    assertEquals("Henesys PQ: Level 10 or above, 3-6 players",((java.util.Map<?,?>)args[1]).get(0));
                    yield 0;
                }
                if(current==2){
                    String summary=(String)args[0];
                    for(String text:List.of("10+ (recommended 10-20)","3-6","10 minutes","Tory","Growlie")){
                        assertTrue(summary.contains(text),text);
                    }
                    assertEquals("Teleport to the Moon Bunny Lobby",((java.util.Map<?,?>)args[1]).get(0));
                }
                yield 0;
            }
            case "warp"->{destinations.add((int)args[0]);yield null;}
            default->throw new AssertionError(method.getName());
        });
        try{WhereLevel.guide(sm);assertEquals(List.of(910010500),destinations);assertEquals(3,step.get());}
        finally{field.getFieldEventFuture().cancel(true);channel.finishAndReleaseAll();}
    }

    @Test void magatiaGuideUsesBothNativeSocietyLobbies() {
        MapProvider.initialize();
        var field=new Field(null,MapProvider.getMapInfo(103000000).orElseThrow());
        var data=new CharacterData(1);var cs=new CharacterStat();cs.setHp(100);data.setCharacterStat(cs);
        var channel=new CrewChannel(null);var user=new User(new Client(null,channel),data);
        try {
            for(int side=0;side<2;side++) {
                int choice=side;
                var menus=new AtomicInteger();var destinations=new ArrayList<List<Object>>();
                ScriptManager sm=(ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),
                        new Class[]{ScriptManager.class},(proxy,method,args)->switch(method.getName()) {
                    case "getUser"->user;case "getField"->field;
                    case "askMenu"->{
                        int next=menus.getAndIncrement();
                        if(next==1) {
                            assertTrue(((String)((java.util.Map<?,?>)args[1]).get(7)).contains("71-85"));
                            yield 7;
                        }
                        if(next==2) {
                            assertTrue(((String)args[0]).contains("maxed Teleport"));
                            yield choice;
                        }
                        yield 0;
                    }
                    case "warp"->{destinations.add(java.util.Arrays.asList(args));yield null;}
                    default->throw new AssertionError("Unexpected guide action: "+method.getName());
                });
                WhereLevel.guide(sm);
                assertEquals(List.of(List.of(side==0?261000011:261000021,"sp")),destinations);
            }
        } finally {field.getFieldEventFuture().cancel(true);channel.finishAndReleaseAll();}
    }

    @Test void normalGuideListsQuestsInPreferredOrderAndMainMenuLast() {
        MapProvider.initialize();var field=new Field(null,MapProvider.getMapInfo(103000000).orElseThrow());
        var data=new CharacterData(1);var cs=new CharacterStat();cs.setHp(100);data.setCharacterStat(cs);
        var channel=new CrewChannel(null);var user=new User(new Client(null,channel),data);
        var steps=new AtomicInteger();var warps=new ArrayList<List<Object>>();
        ScriptManager sm=(ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),new Class[]{ScriptManager.class},
                (proxy,method,args)->switch(method.getName()){
            case "getUser"->user;case "getField"->field;
            case "askMenu"->{
                int step=steps.getAndIncrement();
                if(step==1){
                    var options=(Map<?,?>)args[1];
                    assertFalse(options.containsKey(9), "Dojo stays opt-in");
                    assertEquals(List.of(
                            "Henesys PQ: Level 10 or above, 3-6 players",
                            "Kerning City PQ: Levels 20-200, 3-4 players",
                            "Ludibrium PQ: Levels 30-200, 3-6 players",
                            "Ellin Forest PQ: Levels 44-55, 4-6 Adventurers",
                            "Orbis PQ: Levels 50-200, 3-6 players",
                            "Herb Town / Lord Pirate PQ: Levels 55-100, 3-6 players",
                            "Ludibrium Maze PQ: Levels 51-70, 3-6 players",
                            "Magatia / Romeo and Juliet PQ: Levels 71-85, 4 players",
                            "Zakum battle: Level 50 or above",
                            "\r\nMain Menu"), new ArrayList<>(options.values()));
                    yield 10;
                }
                yield step==0?0:-1;
            }
            case "warp"->{warps.add(java.util.Arrays.asList(args));yield null;}
            default->throw new AssertionError(method.getName());
        });
        try{WhereLevel.guide(sm);assertTrue(warps.isEmpty());}
        finally{field.getFieldEventFuture().cancel(true);channel.finishAndReleaseAll();}
    }
}
