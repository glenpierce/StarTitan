package com.startitan.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class PageController {

    @GetMapping("/")
    public String index() {
        return "index";
    }

    @GetMapping("/login")
    public String loginPage() {
        return "login";
    }

    @GetMapping("/createUser")
    public String createUserPage() {
        return "createUser";
    }

    /** The game list used to live here. */
    @GetMapping("/welcome")
    public String welcomePage() {
        return "redirect:/";
    }
}
