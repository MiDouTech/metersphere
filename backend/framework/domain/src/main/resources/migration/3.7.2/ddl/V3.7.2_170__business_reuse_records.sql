CREATE TABLE business_reuse_record (
 id varchar(64) PRIMARY KEY, organization_id varchar(64) NOT NULL,
 source_project_id varchar(64) NOT NULL, source_type varchar(32) NOT NULL,
 source_id varchar(64) NULL, status varchar(32) NOT NULL, revision int NOT NULL,
 refs_json longtext NOT NULL, supplement_json longtext NULL,
 actor_id varchar(64) NOT NULL, create_time bigint NOT NULL, update_time bigint NOT NULL,
 INDEX reuse_org_time(organization_id,create_time),
 INDEX reuse_source(source_type,source_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE business_reuse_operation (
 organization_id varchar(64) NOT NULL, actor_id varchar(64) NOT NULL,
 operation varchar(32) NOT NULL, request_id varchar(128) NOT NULL,
 request_hash varchar(64) NOT NULL, record_id varchar(64) NOT NULL,
 revision int NOT NULL, status varchar(32) NOT NULL,
 PRIMARY KEY(organization_id,actor_id,operation,request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE business_reuse_revision (
 record_id varchar(64) NOT NULL, revision int NOT NULL, status varchar(32) NOT NULL,
 supplement_json longtext NULL, actor_id varchar(64) NOT NULL,
 reason varchar(1000) NOT NULL, create_time bigint NOT NULL,
 PRIMARY KEY(record_id,revision)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE business_reuse_knowledge_ref (
 record_id varchar(64) NOT NULL, asset_id varchar(64) NOT NULL,
 version_id varchar(64) NOT NULL, branch_key varchar(128) NOT NULL,
 PRIMARY KEY(record_id,version_id,branch_key), INDEX reuse_asset(asset_id,record_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
