DROP TABLE IF EXISTS retail_sale_commits;

ALTER TABLE products
    DROP CHECK chk_products_bottle_price_positive,
    DROP CHECK chk_products_bottle_volume_positive,
    DROP CHECK chk_products_bottle_stock_non_negative,
    DROP COLUMN bottle_price,
    DROP COLUMN bottle_volume_ml,
    DROP COLUMN bottle_stock;
