-- Runs once, when the PostgreSQL data volume is first initialized.
-- POSTGRES_DB already creates the production database (payment); this adds the
-- separate development database on the same server and user.
CREATE DATABASE payment_dev OWNER payment;
