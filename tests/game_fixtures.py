"""Isolated accounts and rooms for the game and personal-app acceptance tests."""
from dataclasses import dataclass

from support import Identity, platform, registered, unique


@dataclass
class EnterprisePlayers:
    tenant: str
    owner: Identity
    role: str

    @classmethod
    def create(cls, game_access=True):
        code = unique("play")
        grants = ["icp:member:invite", "icp:member:manage", "icp:role:manage", "weight:journal:use"]
        if game_access:
            grants.append("games:room:play")
        tenant = platform().call("POST", "/platform/tenants", {
            "code": code, "name": "QA " + code, "permissionCodes": grants,
        })
        tid = tenant["tenant"]["id"]
        owner = registered(tenant["inviteToken"], "host")
        owner.client.switch(tid)
        role = owner.client.role(tid, "Player", ["games:room:play"] if game_access else [])
        return cls(tid, owner, role["id"])

    def set_player_permissions(self, permissions):
        self.owner.client.call("PUT", f"/tenants/{self.tenant}/roles/{self.role}", {
            "name": "Player", "permissionCodes": permissions,
        })

    def recruit(self, prefix="player"):
        token = self.owner.client.invite(self.tenant, self.role)
        user = registered(token, prefix)
        user.client.switch(self.tenant)
        return user

    def room(self, kind, settings=None):
        result = self.owner.client.call("POST", self.rooms_path, {
            "game": kind, "name": unique("match"), "settings": settings or {},
        })
        assert result["game"] == kind and result["status"] == "WAITING"
        return Room(self.rooms_path + "/" + result["id"], result["id"])

    @property
    def rooms_path(self):
        return f"/tenants/{self.tenant}/games/rooms"


@dataclass
class Room:
    path: str
    id: str

    def get(self, who):
        return who.client.call("GET", self.path)

    def join(self, who, role="PLAYER"):
        return who.client.call("POST", self.path + "/join", {"role": role})

    def start(self, who):
        return who.client.call("POST", self.path + "/start")

    def act(self, who, action, payload=None, phase_seq=None):
        body = {"type": action, "payload": payload or {}}
        if phase_seq is not None:
            body["phaseSeq"] = phase_seq
        return who.client.call("POST", self.path + "/actions", body)

    def reject(self, who, action, payload=None):
        who.client.denied("POST", self.path + "/actions", {
            "type": action, "payload": payload or {},
        }, (400, 403, 409, 422))
