box.cfg{
    listen = 3301,
    memtx_memory = 512 * 1024 * 1024,
}

box.schema.user.create('spider', { password = 'spider', if_not_exists = true })
box.schema.user.grant('spider', 'read,write,execute', 'universe', nil, { if_not_exists = true })

local s = box.schema.space.create('KV', { if_not_exists = true })

s:format({
    { name = 'key', type = 'string' },
    { name = 'value', type = 'varbinary', is_nullable = true },
})

s:create_index('primary', {
    if_not_exists = true,
    parts = {
        { field = 'key', type = 'string' }
    }
})

function kv_count()
    return box.space.KV:count()
end