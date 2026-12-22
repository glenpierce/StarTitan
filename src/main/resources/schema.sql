CREATE TABLE IF NOT EXISTS users (
    email VARCHAR(254) PRIMARY KEY,
    hashed_password VARCHAR(254) NOT NULL,
    alias_name VARCHAR(254) NOT NULL,
    privileges INT
);
