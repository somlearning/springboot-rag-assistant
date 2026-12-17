-- One row per day independent of no.of users : how many API requests were allowed.
-- this table grows with  days only
CREATE TABLE api_usage (
    usage_day     DATE PRIMARY KEY,
    request_count INTEGER NOT NULL
);
