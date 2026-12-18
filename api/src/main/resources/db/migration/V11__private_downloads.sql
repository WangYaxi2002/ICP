-- Enterprises must opt in before a role can grant downloads.
INSERT INTO permission (code, name_zh, name_en, description)
VALUES ('icp:file:download', '文件下载', 'File downloads', '');

INSERT INTO menu (name_zh, name_en, route, permission_code, sort_order)
VALUES ('文件下载', 'File downloads', 'downloads', 'icp:file:download', 45);
