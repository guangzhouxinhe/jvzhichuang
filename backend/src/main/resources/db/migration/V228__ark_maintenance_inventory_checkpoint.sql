create table ark_maintenance_inventory_checkpoint (
  scope_key varchar(128) not null,
  provider_project varchar(255) not null,
  checkpoint_json longtext not null,
  primary key (scope_key, provider_project)
);
