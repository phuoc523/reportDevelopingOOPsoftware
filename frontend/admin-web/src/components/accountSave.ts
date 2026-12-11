import type { backend } from "../api/scentStation";
import type { Account, AccountCreateInput, Permission } from "../api/types";

type AccountWriter = Pick<
  typeof backend,
  | "createUser"
  | "updateUserProfile"
  | "updateUserRoles"
  | "updateUserGrants"
  | "updateUserScopes"
  | "updateUserStatus"
  | "resetUserPassword"
>;

export type AccountSaveInput = AccountCreateInput & {
  explicitGrants: Permission[];
  active: boolean;
  locked: boolean;
};

export class AccountSaveError extends Error {
  readonly completed: readonly string[];
  readonly step: string;

  constructor(step: string, completed: readonly string[], reason: unknown) {
    super(
      reason instanceof Error
        ? reason.message
        : "Không thể hoàn thành yêu cầu.",
      { cause: reason },
    );
    this.name = "AccountSaveError";
    this.step = step;
    this.completed = [...completed];
  }
}

function sameValues<T extends string | number>(left: T[], right: T[]): boolean {
  const a = new Set(left);
  const b = new Set(right);
  return a.size === b.size && [...a].every((value) => b.has(value));
}

/** Each write is an independent API transaction. Use the latest confirmed server
 * response to avoid repeating grant cleanup already performed by a role update. */
export async function saveAccount(
  api: AccountWriter,
  platform: boolean,
  input: AccountSaveInput,
  original?: Account,
  editingSelf = false,
): Promise<Account> {
  const completed: string[] = [];
  async function write<T>(step: string, run: () => Promise<T>): Promise<T> {
    try {
      const value = await run();
      completed.push(step);
      return value;
    } catch (reason) {
      throw new AccountSaveError(step, completed, reason);
    }
  }

  let current: Account;
  if (!original) {
    const create: AccountCreateInput = {
      username: input.username,
      email: input.email,
      fullName: input.fullName,
      password: input.password,
      tenantId: input.tenantId,
      roles: input.roles,
      locationIds: input.locationIds,
      machineIds: input.machineIds,
    };
    current = await write("Tạo tài khoản", () =>
      api.createUser(platform, create),
    );
    if (!sameValues(current.explicitGrants, input.explicitGrants))
      current = await write("Phân quyền", () =>
        api.updateUserGrants(platform, current.id, input.explicitGrants),
      );
    return current;
  }

  current = original;
  if (
    current.username !== input.username ||
    current.email !== input.email ||
    current.fullName !== input.fullName
  )
    current = await write("Hồ sơ", () =>
      api.updateUserProfile(
        platform,
        current.id,
        input.email,
        input.fullName,
        input.username,
      ),
    );

  if (!editingSelf) {
    if (!sameValues(current.roles, input.roles))
      current = await write("Vai trò", () =>
        api.updateUserRoles(platform, current.id, input.roles),
      );
    if (!sameValues(current.explicitGrants, input.explicitGrants))
      current = await write("Phân quyền", () =>
        api.updateUserGrants(platform, current.id, input.explicitGrants),
      );
    if (
      !sameValues(current.locationIds, input.locationIds) ||
      !sameValues(current.machineIds, input.machineIds)
    )
      current = await write("Phạm vi", () =>
        api.updateUserScopes(
          platform,
          current.id,
          input.locationIds,
          input.machineIds,
        ),
      );
    if (current.active !== input.active || current.locked !== input.locked)
      current = await write("Trạng thái", () =>
        api.updateUserStatus(platform, current.id, input.active, input.locked),
      );
  }
  if (
    input.password &&
    !original.roles.includes("CUSTOMER") &&
    !current.roles.includes("CUSTOMER")
  )
    await write("Mật khẩu", () =>
      api.resetUserPassword(platform, current.id, input.password),
    );
  return current;
}
