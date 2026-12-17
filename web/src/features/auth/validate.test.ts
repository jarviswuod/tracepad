import { describe, expect, it } from "vitest";
import { deviceNameFromUserAgent } from "./deviceName";
import {
  emailError,
  existingPasswordError,
  newPasswordError,
} from "./validate";
describe("email check", () => {
  it("accepts a normal address, with spaces around it trimmed", () => {
    expect(emailError("ada@example.com")).toBeNull();
    expect(emailError("  ada@example.com ")).toBeNull();
  });
  it.each([
    "",
    "   ",
    "ada",
    "ada@",
    "@example.com",
    "ada@example",
    "a da@example.com",
  ])("rejects %j", (value) => {
    expect(emailError(value)).not.toBeNull();
  });
});
describe("password check", () => {
  it("needs 8 or more characters for a new password", () => {
    expect(newPasswordError("1234567")).toBe(
      "Password must be at least 8 characters.",
    );
    expect(newPasswordError("12345678")).toBeNull();
  });
  it("refuses more than 72 bytes, which BCrypt would cut off", () => {
    expect(newPasswordError("a".repeat(72))).toBeNull();
    expect(newPasswordError("a".repeat(73))).toBe(
      "Password must be at most 72 bytes.",
    );
    expect(newPasswordError("é".repeat(37))).toBe(
      "Password must be at most 72 bytes.",
    );
  });
  it("refuses a new password that is only spaces", () => {
    expect(newPasswordError("        ")).toBe("Enter a password.");
  });
  it("only needs something typed when logging in", () => {
    expect(existingPasswordError("")).not.toBeNull();
    expect(existingPasswordError("x")).toBeNull();
    expect(existingPasswordError("a".repeat(73))).toBe(
      "Password must be at most 72 bytes.",
    );
  });
});
describe("device name", () => {
  it("names the browser and the system", () => {
    expect(
      deviceNameFromUserAgent(
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36",
      ),
    ).toBe("Chrome on Linux");
    expect(
      deviceNameFromUserAgent(
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:130.0) Gecko/20100101 Firefox/130.0",
      ),
    ).toBe("Firefox on Windows");
    expect(deviceNameFromUserAgent("")).toBe("Browser");
  });
});
