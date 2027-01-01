package com.techmonitor.service;

import com.techmonitor.dto.Api.Update;
import com.techmonitor.repository.UpdateRepository;
import java.security.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static java.nio.charset.StandardCharsets.UTF_8;

@Service
@RequiredArgsConstructor
public class UpdateFilterService {
    private final UpdateRepository updates;

    public static String hash(Update update) {
        String identity = update.technology().trim().toLowerCase(Locale.ROOT) + ":" + update.releaseVersion().trim();
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identity.getBytes(UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Transactional(readOnly = true)
    public List<Update> unseen(List<Update> batch) {
        var unique = new LinkedHashMap<String, Update>();
        for (var update : batch) unique.putIfAbsent(hash(update), update);
        if (!unique.isEmpty()) unique.keySet().removeAll(updates.known(unique.keySet()));
        return List.copyOf(unique.values());
    }
}
