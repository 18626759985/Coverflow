<?php
/**
 * CoverFlazw 在线双人猜曲中继。
 *
 * 放置在 KSWeb 网站目录，例如 /coverflow/relay.php。
 * 数据保存在同目录 relay_data/ 下，无需 MySQL。
 */
header('Content-Type: application/json; charset=utf-8');
header('Access-Control-Allow-Origin: *');

/** 留空表示不校验；填写后 App 的 Key 必须一致。 */
$relayKey = '';

function fail($message)
{
    http_response_code(400);
    echo json_encode(array('ok' => false, 'error' => $message), JSON_UNESCAPED_UNICODE);
    exit;
}

function ok($data)
{
    echo json_encode(array_merge(array('ok' => true), $data), JSON_UNESCAPED_UNICODE);
    exit;
}

$raw = file_get_contents('php://input');
$body = json_decode($raw, true);
if (!is_array($body)) fail('请求不是 JSON');

$action = isset($body['action']) ? $body['action'] : '';
if ($relayKey !== '') {
    $given = isset($body['key']) ? (string) $body['key'] : '';
    if ($given !== $relayKey) fail('Key 不正确');
}
$room = isset($body['room']) ? trim((string) $body['room']) : '';
$player = isset($body['player']) ? trim((string) $body['player']) : '';
if ($room === '' || $player === '') fail('缺少房间或游玩号');

$dir = __DIR__ . '/relay_data';
if (!is_dir($dir) && !mkdir($dir, 0777, true)) fail('无法创建中继数据目录');
$file = $dir . '/' . hash('sha256', $room) . '.json';
$lock = fopen($file . '.lock', 'c+');
if (!$lock || !flock($lock, LOCK_EX)) fail('中继服务器繁忙');

$data = array(
    'players' => array(),
    'host' => '',
    'paired' => false,
    'rounds' => array(),
    'current' => 0,
    'answers' => array(),
    'scores' => array(),
);
if (is_file($file)) {
    $saved = json_decode(file_get_contents($file), true);
    if (is_array($saved)) $data = array_merge($data, $saved);
}

if ($action === 'join') {
    $peer = isset($body['peer']) ? trim((string) $body['peer']) : '';
    if (!isset($data['players'][$player])) {
        $data['players'][$player] = $peer;
    }
    if ($data['host'] === '') $data['host'] = $player;
    $data['paired'] = count($data['players']) >= 2;
} elseif ($action === 'publish') {
    if ($player !== $data['host']) fail('只有房主可以发布题目');
    $rounds = isset($body['rounds']) ? $body['rounds'] : '';
    $decoded = is_string($rounds) ? json_decode($rounds, true) : $rounds;
    if (!is_array($decoded) || count($decoded) === 0) fail('题目为空');
    $data['rounds'] = $decoded;
    $data['current'] = 0;
    $data['answers'] = array();
} elseif ($action === 'answer') {
    $round = isset($body['round']) ? (int) $body['round'] : -1;
    $choice = isset($body['choice']) ? (string) $body['choice'] : '';
    if ($round < 0) fail('题目编号错误');
    if (!isset($data['answers'][$round])) $data['answers'][$round] = array();
    if (!isset($data['answers'][$round][$player])) {
        $data['answers'][$round][$player] = array(
            'choice' => $choice,
            'at' => microtime(true),
        );
    }
} elseif ($action === 'score') {
    if ($player !== $data['host']) fail('只有房主可以计分');
    $scores = isset($body['scores']) ? $body['scores'] : array();
    if (is_string($scores)) $scores = json_decode($scores, true);
    if (is_array($scores)) $data['scores'] = $scores;
} elseif ($action === 'advance') {
    if ($player !== $data['host']) fail('只有房主可以切题');
    $round = isset($body['round']) ? (int) $body['round'] : 0;
    $data['current'] = $round + 1;
} elseif ($action !== 'sync') {
    fail('未知操作');
}

file_put_contents($file, json_encode($data, JSON_UNESCAPED_UNICODE), LOCK_EX);
flock($lock, LOCK_UN);
fclose($lock);

ok(array(
    'room' => $room,
    'player' => $player,
    'host' => $data['host'],
    'is_host' => $player === $data['host'],
    'paired' => $data['paired'],
    'players' => array_keys($data['players']),
    'rounds' => $data['rounds'],
    'current' => $data['current'],
    'answers' => $data['answers'],
    'scores' => $data['scores'],
));
