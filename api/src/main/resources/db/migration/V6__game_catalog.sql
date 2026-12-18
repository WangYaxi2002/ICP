INSERT INTO permission (code, name_zh, name_en, description)
VALUES ('games:room:play', '参与休闲游戏', 'Play lounge games', '');

INSERT INTO menu (name_zh, name_en, route, permission_code, sort_order)
VALUES ('休闲游戏', 'Game lounge', 'games', 'games:room:play', 50);
