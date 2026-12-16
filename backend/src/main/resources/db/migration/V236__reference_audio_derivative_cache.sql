CREATE TABLE IF NOT EXISTS reference_audio_derivative (
    cache_key CHAR(64) NOT NULL PRIMARY KEY,
    file_size BIGINT NULL
);
