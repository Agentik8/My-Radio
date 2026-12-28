package com.agentik8.myradio;

import java.util.ArrayList;
import java.util.List;

public final class TrackHistoryPolicy {
    private TrackHistoryPolicy() {}
    public static List<String> prependDistinct(List<String> previous, String title, int limit) {
        ArrayList<String> result=new ArrayList<>();
        if (title==null || title.trim().isEmpty() || limit<=0) return result;
        result.add(title);
        if (previous!=null) for (String item:previous) {
            if (item==null || item.trim().isEmpty() || title.equals(item) || result.contains(item)) continue;
            result.add(item);
            if (result.size()>=limit) break;
        }
        return result;
    }
}
