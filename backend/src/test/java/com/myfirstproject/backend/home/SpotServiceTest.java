package com.myfirstproject.backend.home;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** refine-ranking-cache-ttl-and-eviction 1.1：SpotService 归位为纯回源 DB 层。 */
class SpotServiceTest {

    private final HotAttractionsRepository repo = mock(HotAttractionsRepository.class);
    private final SpotService spots = new SpotService(repo);

    @Test
    void getRankingQueriesRepositoryAndProjectsPublicFourKeys() {
        given(repo.rank()).willReturn(List.of(Map.of(
                "attractionId", "a-1", "slug", "the-forbidden-city",
                "nameEn", "The Forbidden City", "cityCode", "CN-BJ", "pv7", 42L)));

        List<Map<String, Object>> ranking = spots.getRanking("heat");

        assertThat(ranking).hasSize(1);
        assertThat(ranking.get(0)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "attractionId", "a-1", "slug", "the-forbidden-city",
                "nameEn", "The Forbidden City", "cityCode", "CN-BJ"));
    }

    @Test
    void unknownTypeRejected() {
        assertThatThrownBy(() -> spots.getRanking("cold"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(repo);
    }
}
