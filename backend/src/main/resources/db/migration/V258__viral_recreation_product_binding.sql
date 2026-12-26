create table viral_recreation_product_binding (
  id bigint primary key auto_increment,
  tenant_id bigint not null,
  project_id bigint not null,
  task_id bigint not null,
  storyboard_id bigint not null,
  product_id bigint not null,
  sku_id bigint not null,
  sku_version bigint not null,
  views_snapshot_json longtext not null,
  created_by bigint not null,
  created_at datetime not null,
  unique key uk_viral_recreation_product_task (tenant_id, project_id, task_id),
  index idx_viral_recreation_product_sku (tenant_id, product_id, sku_id, created_at)
);
