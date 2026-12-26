create table product_catalog (
  id bigint primary key auto_increment,
  tenant_id bigint not null,
  name varchar(160) not null,
  description text null,
  status varchar(32) not null default 'ACTIVE',
  created_by bigint not null,
  created_at datetime not null,
  updated_at datetime not null,
  deleted_at datetime null,
  index idx_product_catalog_tenant (tenant_id, status, id)
);
create table product_catalog_sku (
  id bigint primary key auto_increment,
  tenant_id bigint not null,
  product_id bigint not null,
  sku_code varchar(80) not null,
  name varchar(160) not null,
  description text null,
  version bigint not null default 1,
  created_at datetime not null,
  updated_at datetime not null,
  deleted_at datetime null,
  unique key uk_product_catalog_sku (tenant_id, product_id, sku_code),
  index idx_product_catalog_sku_product (tenant_id, product_id, id)
);
create table product_catalog_view (
  id bigint primary key auto_increment,
  tenant_id bigint not null,
  product_id bigint not null,
  sku_id bigint not null,
  view_type varchar(16) not null,
  object_key varchar(512) not null,
  mime_type varchar(128) not null,
  file_size bigint not null,
  etag varchar(128) null,
  version bigint not null default 1,
  created_by bigint not null,
  created_at datetime not null,
  deleted_at datetime null,
  unique key uk_product_catalog_view (tenant_id, sku_id, view_type, version),
  index idx_product_catalog_view_sku (tenant_id, product_id, sku_id, view_type, deleted_at)
);
