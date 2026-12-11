import assert from "node:assert/strict";
import { test } from "node:test";
import {
  AccountSaveError,
  saveAccount,
} from "../src/components/accountSave.ts";
import type { AccountSaveInput } from "../src/components/accountSave.ts";
import type { Account } from "../src/api/types.ts";

const original: Account = {
  id: 15,
  username: "tech",
  email: "tech@example.org",
  fullName: "Tech",
  tenantId: 1,
  roles: ["TECHNICIAN"],
  explicitGrants: ["DIAGNOSTIC_SPRAY"],
  locationIds: [42],
  machineIds: [],
  active: true,
  locked: false,
};
const input: AccountSaveInput = { ...original, password: "" };

function fixture(initial: Account = original) {
  const calls: string[] = [];
  let current: Account = { ...initial };
  const api: Parameters<typeof saveAccount>[0] = {
    createUser: async (_platform, data) => {
      calls.push("create");
      current = {
        id: 16,
        username: data.username,
        email: data.email,
        fullName: data.fullName,
        tenantId: data.tenantId,
        roles: data.roles,
        locationIds: data.locationIds,
        machineIds: data.machineIds,
        explicitGrants: [],
        active: true,
        locked: false,
      };
      return current;
    },
    updateUserProfile: async (_p, _id, email, fullName, username) => {
      calls.push("profile");
      current = {
        ...current,
        email,
        fullName,
        username: username ?? current.username,
      };
      return current;
    },
    updateUserRoles: async (_p, _id, roles) => {
      calls.push("roles");
      current = {
        ...current,
        roles,
        explicitGrants: current.explicitGrants.filter(
          (grant) =>
            grant === "DIAGNOSTIC_SPRAY" && roles.includes("TECHNICIAN"),
        ),
      };
      return current;
    },
    updateUserGrants: async (_p, _id, explicitGrants) => {
      calls.push("grants");
      current = { ...current, explicitGrants };
      return current;
    },
    updateUserScopes: async (_p, _id, locationIds, machineIds) => {
      calls.push("scopes");
      current = { ...current, locationIds, machineIds };
      return current;
    },
    updateUserStatus: async (_p, _id, active, locked) => {
      calls.push("status");
      current = { ...current, active, locked };
      return current;
    },
    resetUserPassword: async () => {
      calls.push("password");
    },
  };
  return { calls, api };
}

test("unchanged account sends no mutation request", async () => {
  const { calls, api } = fixture();
  assert.deepEqual(await saveAccount(api, false, input, original), original);
  assert.deepEqual(calls, []);
});

test("role change uses returned grant state instead of redundantly clearing grants", async () => {
  const { calls, api } = fixture();
  const result = await saveAccount(
    api,
    false,
    { ...input, roles: ["INVENTORY_STAFF"], explicitGrants: [] },
    original,
  );
  assert.deepEqual(calls, ["roles"]);
  assert.deepEqual(result.explicitGrants, []);
});

test("retained compatible grant is not written again after role change", async () => {
  const { calls, api } = fixture();
  const result = await saveAccount(
    api,
    false,
    { ...input, roles: ["TECHNICIAN", "INVENTORY_STAFF"] },
    original,
  );
  assert.deepEqual(calls, ["roles"]);
  assert.deepEqual(result.explicitGrants, ["DIAGNOSTIC_SPRAY"]);
});

test("new compatible grant still requires a write after role change", async () => {
  const withoutGrant: Account = { ...original, explicitGrants: [] };
  const { calls, api } = fixture(withoutGrant);
  const result = await saveAccount(
    api,
    false,
    {
      ...input,
      roles: ["TECHNICIAN", "INVENTORY_STAFF"],
      explicitGrants: ["DIAGNOSTIC_SPRAY"],
    },
    withoutGrant,
  );
  assert.deepEqual(calls, ["roles", "grants"]);
  assert.deepEqual(result.explicitGrants, ["DIAGNOSTIC_SPRAY"]);
});

test("partial create reports confirmed steps and does not attempt later writes", async () => {
  const { calls, api } = fixture();
  api.updateUserGrants = async () => {
    calls.push("grants");
    throw new Error("network failure");
  };
  await assert.rejects(
    saveAccount(api, false, { ...input, password: "temporary-password" }),
    (error: unknown) =>
      error instanceof AccountSaveError &&
      error.step === "Phân quyền" &&
      error.completed.join() === "Tạo tài khoản",
  );
  assert.deepEqual(calls, ["create", "grants"]);
});

test("failed role update stops later mutations and reports completed profile", async () => {
  const { calls, api } = fixture();
  api.updateUserRoles = async () => {
    calls.push("roles");
    throw new Error("conflict");
  };
  await assert.rejects(
    saveAccount(
      api,
      false,
      {
        ...input,
        fullName: "Updated",
        roles: ["INVENTORY_STAFF"],
        explicitGrants: [],
        locked: true,
      },
      original,
    ),
    (error: unknown) =>
      error instanceof AccountSaveError &&
      error.step === "Vai trò" &&
      error.completed.join() === "Hồ sơ",
  );
  assert.deepEqual(calls, ["profile", "roles"]);
});
