package com.documind.user;

import java.util.UUID;
import com.documind.common.ApiException;
import org.springframework.stereotype.Service;

@Service
public class ProfileService {
    private final UserRepository users;
    public ProfileService(UserRepository users) { this.users=users; }
    public UserRepository.Profile get(UUID userId) { return users.profile(userId).orElseThrow(ApiException::unauthorized); }
    public UserRepository.Profile update(UUID userId, String name) { users.updateName(userId,name); return get(userId); }
}
