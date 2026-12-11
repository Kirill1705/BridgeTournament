package thor.bridge_tournament.core.port.output.repository;

import java.util.UUID;

public interface UserProfileMergeRepository {
    void merge(UUID source, UUID target);
}
