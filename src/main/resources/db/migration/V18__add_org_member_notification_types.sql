-- notifications.type has its own DB-level allow-list independent of the Java
-- NotificationType enum (see V15__add_system_usage_file_category.sql for the same
-- pattern) -- adding ORG_MEMBER_REMOVED/ORG_MEMBER_LEFT to the enum without updating
-- this constraint too makes every member-removal/leave-organization notification
-- fail with notifications_type_check.
ALTER TABLE notifications DROP CONSTRAINT notifications_type_check;

ALTER TABLE notifications ADD CONSTRAINT notifications_type_check
    CHECK (((type)::text = ANY ((ARRAY['ORG_JOIN_REQUEST'::character varying, 'ORG_JOIN_APPROVED'::character varying, 'ORG_JOIN_REJECTED'::character varying, 'ORG_MEMBER_REMOVED'::character varying, 'ORG_MEMBER_LEFT'::character varying])::text[])));
