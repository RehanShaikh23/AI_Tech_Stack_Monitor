package com.techmonitor;

import com.techmonitor.dto.Api.Update;
import com.techmonitor.repository.UpdateRepository;
import com.techmonitor.service.UpdateFilterService;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class UpdateFilterServiceTest {
    private final UpdateRepository updates = mock(UpdateRepository.class);
    private final UpdateFilterService service = new UpdateFilterService(updates);

    private Update release(String name, String version) {
        return new Update(name, version, "https://github.com/facebook/react/releases", "Notes", Instant.EPOCH, null);
    }

    @Test void normalizesAndDeduplicatesWithoutConsumingARelease() {
        var old = release("React", "18");
        var next = release(" React ", " 19 ");
        var hash = UpdateFilterService.hash(next);
        assertThat(hash).hasSize(64).isEqualTo(UpdateFilterService.hash(release("react", "19")));
        when(updates.known(anyCollection())).thenReturn(Set.of(UpdateFilterService.hash(old)));
        var batch = List.of(old, next, release("REACT", "19"));
        assertThat(service.unseen(batch)).containsExactly(next);
        assertThat(service.unseen(batch)).containsExactly(next);
        verify(updates, times(2)).known(anyCollection());
        verifyNoMoreInteractions(updates);
    }

    @Test void noDatabaseRoundtripForEmptyBatch() {
        assertThat(service.unseen(List.of())).isEmpty();
        verifyNoInteractions(updates);
    }
}
