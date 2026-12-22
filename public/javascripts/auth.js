// Submits the login and sign-up forms: on success the server answers with the next page, otherwise with a message.
const form = document.querySelector("form");
const message = document.querySelector(".message");

form.addEventListener("submit", async (event) => {
    event.preventDefault();
    const {confirmPassword, ...fields} = Object.fromEntries(new FormData(form));
    if (confirmPassword !== undefined && confirmPassword !== fields.password) {
        message.textContent = "The passwords don't match.";
        return;
    }

    const button = form.querySelector("button");
    button.disabled = true;
    message.textContent = "";
    try {
        const response = await fetch(form.getAttribute("action"), {
            method: "POST",
            headers: {"Content-Type": "application/json", "Accept": "text/plain"},
            body: JSON.stringify(fields)
        });
        if (response.ok) {
            window.location = await response.text();
            return;
        }
        message.textContent = response.status < 500
            ? await response.text()
            : "Something went wrong. Please try again.";
    } catch {
        message.textContent = "Can't reach the server. Please try again.";
    }
    button.disabled = false;
});
