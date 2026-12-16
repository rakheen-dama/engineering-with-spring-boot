-- One endpoint per merchant and URL: registering the same URL again (a merchant's server restarting) returns the
-- existing endpoint and its secret instead of adding a second one, which would get every event twice.
CREATE UNIQUE INDEX endpoints_merchant_url ON endpoints (merchant_id, url);
