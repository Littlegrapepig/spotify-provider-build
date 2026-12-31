package org.pcs.ambridge;
import java.util.*;
public class SchemaTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[]args){
        Map<String,List<String>> m=new LinkedHashMap<>();
        m.put("pending_scrobbles",Arrays.asList("artist","track","timeMs"));
        m.put("summary",Arrays.asList("title","played_at","artist","play_count"));
        check(Schema.choose(m)==null);
        m.put("scrobbles",Arrays.asList("artist_name","track","timeMs","album","private","event"));
        check(Schema.choose(m).select().equals("SELECT \"timeMs\",\"artist_name\",\"track\",\"event\" FROM \"scrobbles\" LIMIT 500001"));
        m.put("play_events",Arrays.asList("artist","title","played_at"));
        check(Schema.choose(m)==null);
        m.remove("scrobbles");
        check(Schema.choose(m).select().equals("SELECT \"played_at\",\"artist\",\"title\" FROM \"play_events\" LIMIT 500001"));
        check(Schema.quote("s\"x").equals("\"s\"\"x\""));
        System.out.println("PASS schema simulation, excluded tables, ambiguous tables, column projection");
    }
}
