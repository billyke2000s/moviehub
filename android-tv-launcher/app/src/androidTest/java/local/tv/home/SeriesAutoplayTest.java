package local.tv.home;

import static org.junit.Assert.*;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.util.*;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Fixture metadata only: never contact a provider or TMDB. */
@RunWith(AndroidJUnit4.class)
public final class SeriesAutoplayTest {

    private JSONObject episode(int number, String date) throws Exception {
        return new JSONObject()
            .put("episode_number", number)
            .put("air_date", date)
            .put("name", "Episode " + number);
    }

    private JSONObject season(JSONObject... episodes) throws Exception {
        JSONArray list = new JSONArray();
        for (JSONObject episode : episodes) list.put(episode);
        return new JSONObject().put("episodes", list);
    }

    private JSONObject current() throws Exception {
        return new JSONObject()
            .put("id", 123)
            .put("name", "Fixture show")
            .put("imdb_id", "tt123456")
            .put("media_type", "tv")
            .put("season", 1)
            .put("episode", 2)
            .put("episodeKey", "123:1:2");
    }

    @Test
    public void crossesSeasonBoundaryUsingActualCatalogueNumbersAndFreshHistoryKeys() throws Exception {
        Map<String, JSONObject> fixtures = new HashMap<>();
        fixtures.put("tv/123/season/1", season(episode(1, "2020-01-01"), episode(2, "2020-01-02")));
        fixtures.put(
            "tv/123",
            new JSONObject(
                "{\"seasons\":[{\"season_number\":0,\"episode_count\":9},{\"season_number\":3,\"episode_count\":1},{\"season_number\":2,\"episode_count\":2}]}"
            )
        );
        fixtures.put("tv/123/season/2", season(episode(1, "2021-01-01"), episode(2, "2021-01-02")));
        JSONObject before = current();
        SeriesPlayback.Next next = SeriesPlayback.resolve(before, 1, 2, fixtures::get, "2026-10-22");
        assertEquals(2, next.season);
        assertEquals(1, next.episode);
        assertEquals("123:2:1", next.metadata.getString("episodeKey"));
        assertEquals("Episode 1", next.metadata.getString("episodeTitle"));
        assertEquals("123:1:2", before.getString("episodeKey"));
    }

    @Test
    public void missingPackEpisodeIsNotConfusedWithASeasonFinale() throws Exception {
        JSONObject response = season(episode(2, "2020-01-01"), episode(3, "2020-01-02"));
        SeriesPlayback.Next next = SeriesPlayback.resolve(
            current(),
            1,
            2,
            path -> {
                assertEquals("tv/123/season/1", path);
                return response;
            },
            "2026-10-22"
        );
        assertEquals(1, next.season);
        assertEquals(3, next.episode);
    }

    @Test
    public void stopsAtUnairedEpisodeInsteadOfSkippingToAnotherSeason() throws Exception {
        JSONObject response = season(episode(2, "2020-01-01"), episode(3, "2099-01-01"));
        assertNull(
            SeriesPlayback.resolve(
                current(),
                1,
                2,
                path -> {
                    assertEquals("tv/123/season/1", path);
                    return response;
                },
                "2026-10-22"
            )
        );
    }

    @Test
    public void stopsAtEndOfShowAndRefusesToInventEpisodes() throws Exception {
        assertNull(
            SeriesPlayback.resolve(
                current(),
                1,
                2,
                path ->
                    path.endsWith("/season/1")
                        ? season(episode(2, "2020-01-01"))
                        : new JSONObject("{\"seasons\":[]}"),
                "2026-10-22"
            )
        );
        try {
            SeriesPlayback.resolve(current(), 1, 2, path -> season(episode(1, "2020-01-01")), "2026-10-22");
            fail("Must verify the current episode");
        } catch (IllegalArgumentException expected) {}
    }

}
