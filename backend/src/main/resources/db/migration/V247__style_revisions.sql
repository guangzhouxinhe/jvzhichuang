alter table style_library add column family_code varchar(64);
alter table style_library add column active_name varchar(120);
alter table style_library add column art_rules text;
create unique index uk_style_active_name on style_library(active_name);
create index idx_style_family on style_library(family_code);
