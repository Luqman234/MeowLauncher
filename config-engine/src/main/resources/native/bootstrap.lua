-- Trusted launcher code. Imported scripts receive only the environment below.
local sources = ...
local getinfo, check = debug.getinfo, error
local pack, concat, next, type = string.pack, table.concat, next, type
local match, replace = string.match, string.gsub
local records, nodes, bytes = {}, 0, 0

local function text(value)
    if #value > 8192 then check("Configuration string exceeds 8192 bytes", 0) end
    bytes = bytes + #value + 4
    if bytes > 200000 then check("Configuration output is too large", 0) end
    return pack(">s4", value)
end

local function encode(value, depth)
    nodes = nodes + 1
    if nodes > 4096 or depth > 12 then check("Configuration table is too large or cyclic", 0) end
    local kind = type(value)
    if kind == "string" then return "s" .. text(value) end
    if kind == "number" then
        if value ~= value or value == math.huge or value == -math.huge then
            check("Configuration numbers must be finite", 0)
        end
        return "n" .. pack(">d", value)
    end
    if kind == "boolean" then return value and "t" or "f" end
    if kind ~= "table" then check("Unsupported configuration value: " .. kind, 0) end

    local size, last, keys = 0, 0, nil
    for key in next, value do
        local key_type = type(key)
        if key_type == "number" and key >= 1 and key <= 4096 and key % 1 == 0 then
            if keys == "string" then check("Cannot mix array and named fields", 0) end
            keys = "number"
            if key > last then last = key end
        elseif key_type == "string" then
            if keys == "number" then check("Cannot mix array and named fields", 0) end
            keys = "string"
        else
            check("Invalid configuration table key", 0)
        end
        size = size + 1
        if size > 4096 then check("Configuration table is too large", 0) end
    end

    local parts = {keys == "number" and "a" or "o", pack(">I4", size)}
    if keys == "number" then
        if last ~= size then check("Configuration arrays must be contiguous", 0) end
        for i = 1, size do parts[#parts + 1] = encode(value[i], depth + 1) end
    else
        for key, item in next, value do
            parts[#parts + 1] = text(key)
            parts[#parts + 1] = encode(item, depth + 1)
        end
    end
    return concat(parts)
end

local function declare(kind, argc, ...)
    local caller = getinfo(3, "Sl")
    for i = 1, argc do
        if select(i, ...) == nil then check(kind .. " requires a value for argument " .. i, 3) end
    end
    if select("#", ...) ~= argc then check(kind .. " expects " .. argc .. " argument(s)", 3) end
    if #records >= 128 then check("Too many launcher API calls", 3) end
    -- Only trusted code catches serialization errors. Budget errors are immediately rethrown.
    local ok, payload = pcall(encode, {...}, 0)
    if not ok then check(payload, 3) end
    records[#records + 1] = text(kind) .. text(caller.source:sub(2)) ..
        pack(">i4", caller.currentline) .. payload
end

local function api(name, methods)
    return setmetatable({}, {
        __metatable = false,
        __index = function(_, key)
            local member = methods[key]
            if member == nil then check("Unknown launcher API " .. name .. "." .. tostring(key), 2) end
            return member
        end,
        __newindex = function() check("Launcher API is read-only", 2) end,
    })
end

local launcher = api("launcher", {
    api_version = 1,
    setup = function(...) declare("setup", 1, ...) end,
    widget = api("launcher.widget", {
        create = function(...) declare("widget.create", 1, ...) end,
    }),
    dock = api("launcher.dock", {
        create = function(...) declare("dock.create", 1, ...) end,
    }),
    bind = function(...) declare("bind", 2, ...) end,
})

-- String methods share Lua's original string table. Remove everything outside the allowlist.
local string_api = {byte = true, char = true, find = true, len = true, lower = true,
    rep = true, reverse = true, sub = true, upper = true}
for key in next, string do
    if not string_api[key] then string[key] = nil end
end
-- Lua patterns can do disproportionate work inside C. Expose only literal search.
local find = string.find
string.find = function(subject, needle, start) return find(subject, needle, start, true) end
-- Keep a private copy of the sub function for trusted source locations.
local safe_string = {}
for key, value in next, string do safe_string[key] = value end
getmetatable("").__index = safe_string

local env = {
    assert = assert, error = error, ipairs = ipairs, next = next, pairs = pairs,
    rawequal = rawequal, rawget = rawget, rawlen = rawlen, select = select,
    tonumber = tonumber, tostring = tostring, type = type,
    math = {}, string = string, table = {concat = table.concat, insert = table.insert, remove = table.remove},
    utf8 = {char = utf8.char, codepoint = utf8.codepoint, len = utf8.len, codes = utf8.codes, offset = utf8.offset},
}
for key, value in next, math do env.math[key] = value end
env._G = env
local loaded, loading = {}, {}
local function run(path)
    local source = sources[path]
    if not source then check("Configuration module is missing: " .. path, 3) end
    local chunk, message = load(source, "@" .. path, "t", env)
    if not chunk then check(message, 0) end
    return chunk()
end

function env.require(name)
    if name == "launcher" then return launcher end
    if type(name) ~= "string" or #name > 180 or not match(name, "^[A-Za-z_][A-Za-z0-9_.]*$")
        or match(name, "%.%.") or match(name, "%.$") then
        check("Invalid configuration module name", 2)
    end
    local path = replace(name, "%.", "/") .. ".lua"
    if path == "init.lua" then check("init.lua is the entry point and cannot be imported", 2) end
    if loading[path] then check("Circular configuration import: " .. path, 2) end
    if loaded[path] ~= nil then return loaded[path] end
    loading[path] = true
    local result = run(path)
    loading[path] = nil
    if result == nil then result = true end
    loaded[path] = result
    return result
end

run("init.lua")
return pack(">I4", #records) .. concat(records)
