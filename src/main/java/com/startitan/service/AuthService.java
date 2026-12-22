package com.startitan.service;

import com.startitan.persistence.UserAccount;
import com.startitan.persistence.UserAccountRepository;
import java.util.Optional;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    private final UserAccountRepository userRepository;
    private final BCryptPasswordEncoder passwordEncoder;

    public AuthService(UserAccountRepository userRepository, BCryptPasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    public boolean login(String username, String password) {
        Optional<UserAccount> user = userRepository.findByEmail(username);
        return user.map(account -> passwordEncoder.matches(password, account.getHashedPassword())).orElse(false);
    }

    /** Returns false, leaving the existing account untouched, if the username is already taken. */
    public boolean createUser(String username, String password, String alias) {
        if (userRepository.existsById(username)) {
            return false;
        }

        UserAccount user = new UserAccount();
        user.setEmail(username);
        user.setAlias(alias == null || alias.isBlank() ? username : alias);
        user.setHashedPassword(passwordEncoder.encode(password));
        userRepository.save(user);
        return true;
    }
}

