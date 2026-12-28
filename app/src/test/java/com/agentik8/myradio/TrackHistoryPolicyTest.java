package com.agentik8.myradio;
import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;
public class TrackHistoryPolicyTest {
    @Test public void prependsNewestAndRemovesDuplicates() {
        assertEquals(Arrays.asList("new","old","older"),TrackHistoryPolicy.prependDistinct(Arrays.asList("old","new","old","older"),"new",10));
    }
    @Test public void enforcesLimit() {
        assertEquals(Arrays.asList("new","a","b"),TrackHistoryPolicy.prependDistinct(Arrays.asList("a","b","c"),"new",3));
    }
    @Test public void handlesEmptyInput() {
        assertEquals(Collections.emptyList(),TrackHistoryPolicy.prependDistinct(null," ",10));
        assertEquals(Collections.emptyList(),TrackHistoryPolicy.prependDistinct(Arrays.asList("a"),"new",0));
    }
}
