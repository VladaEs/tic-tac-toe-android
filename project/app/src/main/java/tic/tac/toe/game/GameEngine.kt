package tic.tac.toe.game

import kotlin.math.abs
import kotlin.random.Random
import tic.tac.toe.model.BoardConfig
import tic.tac.toe.model.BoardState
import tic.tac.toe.model.CellPosition
import tic.tac.toe.model.Mark

object GameEngine {
    const val EXPERIENCED_ERROR_CHANCE = 0.0 // set to 0.15 to get a 15% chance of a mistake
    const val EXPERIENCED_MAX_SEARCH_DEPTH = 4
    const val EXPERIENCED_LARGE_BOARD_SEARCH_DEPTH = 3
    const val EXPERIENCED_HUGE_BOARD_SEARCH_DEPTH = 2
    const val EXPERIENCED_MAX_CANDIDATE_MOVES = 12

    private const val WIN_SCORE = 1_000_000
    private const val SEARCH_INFINITY = 2_000_000

    private data class Direction(
        val rowStep: Int,
        val columnStep: Int,
    )

    private val directions = listOf(
        Direction(rowStep = 0, columnStep = 1),
        Direction(rowStep = 1, columnStep = 0),
        Direction(rowStep = 1, columnStep = 1),
        Direction(rowStep = 1, columnStep = -1),
    )

    fun emptyBoard(config: BoardConfig = BoardConfig.CLASSIC): BoardState = BoardState(config)

    fun tryPlaceMark(
        board: BoardState,
        position: CellPosition,
        mark: Mark,
    ): BoardState? {
        if (!board.contains(position) || board[position] != null) return null

        val updatedCells = board.cells.toMutableList().apply {
            this[board.indexOf(position)] = mark
        }
        return board.copy(cells = updatedCells)
    }

    fun winner(board: BoardState, lastMove: CellPosition? = null): Mark? {
        if (lastMove != null) return winningMarkAt(board, lastMove)

        return board.cells.indices.firstNotNullOfOrNull { index ->
            winningMarkAt(board, board.positionOf(index)!!)
        }
    }

    fun availableMoves(board: BoardState): List<CellPosition> = board.cells.indices
        .asSequence()
        .filter { board.cells[it] == null }
        .map { board.positionOf(it)!! }
        .toList()

    fun isFull(board: BoardState): Boolean = board.cells.none { it == null }

    fun isDraw(board: BoardState): Boolean = winner(board) == null && isFull(board)

    fun chooseBeginnerMove(
        board: BoardState,
        random: Random = Random.Default,
    ): CellPosition? =
        availableMoves(board).randomOrNull(random)

    fun chooseExperiencedMove(
        board: BoardState,
        androidMark: Mark,
        errorChance: Double = EXPERIENCED_ERROR_CHANCE,
        random: Random = Random.Default,
    ): CellPosition? {
        require(errorChance in 0.0..1.0) { "Error chance must be between 0.0 and 1.0" }

        if (winner(board) != null) return null

        if (errorChance > 0.0 && random.nextDouble() < errorChance) {
            return chooseBeginnerMove(board, random)
        }

        // A winning move does not need a search: no future reply can improve on it.
        findImmediateWinningMove(board, androidMark)?.let { return it }

        val availableMoves = availableMoves(board)
        if (availableMoves.isEmpty()) return null

        val searchDepth = experiencedSearchDepth(board, availableMoves.size)
        val bestMoves = mutableListOf<CellPosition>()
        var bestScore = -SEARCH_INFINITY

        orderedCandidateMoves(board, androidMark).forEach { move ->
            val nextBoard = tryPlaceMark(board, move, androidMark) ?: return@forEach
            val score = minimax(
                board = nextBoard,
                currentMark = androidMark.opposite(),
                androidMark = androidMark,
                lastMove = move,
                depthRemaining = searchDepth - 1,
                alphaStart = -SEARCH_INFINITY,
                betaStart = SEARCH_INFINITY,
            )

            when {
                score > bestScore -> {
                    bestScore = score
                    bestMoves.clear()
                    bestMoves += move
                }
                score == bestScore -> bestMoves += move
            }
        }

        return bestMoves.randomOrNull(random)
    }

    private fun minimax(
        board: BoardState,
        currentMark: Mark,
        androidMark: Mark,
        lastMove: CellPosition,
        depthRemaining: Int,
        alphaStart: Int,
        betaStart: Int,
    ): Int {
        winner(board, lastMove)?.let { winningMark ->
            return if (winningMark == androidMark) {
                WIN_SCORE + depthRemaining
            } else {
                -WIN_SCORE - depthRemaining
            }
        }
        if (isFull(board)) return 0
        if (depthRemaining == 0) return evaluateBoard(board, androidMark)

        var alpha = alphaStart
        var beta = betaStart
        val maximizing = currentMark == androidMark
        var bestScore = if (maximizing) -SEARCH_INFINITY else SEARCH_INFINITY

        for (move in orderedCandidateMoves(board, currentMark)) {
            val nextBoard = tryPlaceMark(board, move, currentMark) ?: continue
            val score = minimax(
                board = nextBoard,
                currentMark = currentMark.opposite(),
                androidMark = androidMark,
                lastMove = move,
                depthRemaining = depthRemaining - 1,
                alphaStart = alpha,
                betaStart = beta,
            )

            if (maximizing) {
                bestScore = maxOf(bestScore, score)
                alpha = maxOf(alpha, bestScore)
            } else {
                bestScore = minOf(bestScore, score)
                beta = minOf(beta, bestScore)
            }

            // The opponent already has a better alternative, so this branch
            // cannot affect the final choice.
            if (beta <= alpha) break
        }

        return bestScore
    }

    private fun experiencedSearchDepth(board: BoardState, availableMoveCount: Int): Int = minOf(
        availableMoveCount,
        when {
            board.config.cellCount <= BoardConfig.CLASSIC.cellCount -> availableMoveCount
            board.config.cellCount <= 25 -> EXPERIENCED_MAX_SEARCH_DEPTH
            board.config.cellCount <= 100 -> EXPERIENCED_LARGE_BOARD_SEARCH_DEPTH
            else -> EXPERIENCED_HUGE_BOARD_SEARCH_DEPTH
        },
    )

    private fun orderedCandidateMoves(
        board: BoardState,
        currentMark: Mark,
    ): List<CellPosition> {
        val moves = availableMoves(board)
        val limit = if (board.config.cellCount <= BoardConfig.CLASSIC.cellCount) {
            moves.size
        } else {
            EXPERIENCED_MAX_CANDIDATE_MOVES
        }

        return moves
            .sortedWith(
                compareByDescending<CellPosition> { position ->
                    candidatePriority(board, position, currentMark)
                }.thenBy { it.row }.thenBy { it.column },
            )
            .take(limit)
    }

    private fun candidatePriority(
        board: BoardState,
        position: CellPosition,
        currentMark: Mark,
    ): Int {
        if (isWinningMove(board, position, currentMark)) return WIN_SCORE
        if (isWinningMove(board, position, currentMark.opposite())) return WIN_SCORE / 2

        var score = 0
        directions.forEach { direction ->
            val reverse = Direction(-direction.rowStep, -direction.columnStep)
            val ownRun = 1 +
                countMatchingMarks(board, position, direction, currentMark) +
                countMatchingMarks(board, position, reverse, currentMark)
            val opponentRun = 1 +
                countMatchingMarks(board, position, direction, currentMark.opposite()) +
                countMatchingMarks(board, position, reverse, currentMark.opposite())
            score += ownRun * ownRun * 100
            score += opponentRun * opponentRun * 80
        }

        // Prefer the centre when tactical values are equal.
        score -= abs(position.row * 2 - (board.height - 1))
        score -= abs(position.column * 2 - (board.width - 1))
        return score
    }

    private fun evaluateBoard(board: BoardState, androidMark: Mark): Int =
        linePotentialScore(board, androidMark) -
            linePotentialScore(board, androidMark.opposite())

    private fun linePotentialScore(board: BoardState, mark: Mark): Int {
        var score = 0

        board.cells.indices.forEach { index ->
            val start = board.positionOf(index) ?: return@forEach
            if (board[start] != mark) return@forEach

            directions.forEach { direction ->
                val previous = CellPosition(
                    row = start.row - direction.rowStep,
                    column = start.column - direction.columnStep,
                )
                if (board.contains(previous) && board[previous] == mark) return@forEach

                val runLength = 1 + countMatchingMarks(board, start, direction, mark)
                val afterRun = CellPosition(
                    row = start.row + direction.rowStep * runLength,
                    column = start.column + direction.columnStep * runLength,
                )
                val openEnds = listOf(previous, afterRun).count { position ->
                    board.contains(position) && board[position] == null
                }

                if (openEnds > 0) {
                    score += runValue(runLength) * openEnds
                }
            }
        }

        return score
    }

    private fun runValue(length: Int): Int {
        var value = 1
        repeat(length) {
            value = (value * 8).coerceAtMost(WIN_SCORE / 10)
        }
        return value
    }

    private fun findImmediateWinningMove(
        board: BoardState,
        mark: Mark,
    ): CellPosition? = availableMoves(board).firstOrNull { position ->
        isWinningMove(board, position, mark)
    }

    private fun isWinningMove(
        board: BoardState,
        position: CellPosition,
        mark: Mark,
    ): Boolean {
        if (!board.contains(position) || board[position] != null) return false
        return hasWinningDirection(board, position, mark)
    }

    private fun winningMarkAt(board: BoardState, position: CellPosition): Mark? {
        val mark = board[position] ?: return null
        return mark.takeIf { hasWinningDirection(board, position, mark) }
    }

    private fun hasWinningDirection(
        board: BoardState,
        position: CellPosition,
        mark: Mark,
    ): Boolean = directions.any { direction ->
        val forwardCount = countMatchingMarks(board, position, direction, mark)
        val backwardCount = countMatchingMarks(
            board = board,
            start = position,
            direction = Direction(-direction.rowStep, -direction.columnStep),
            mark = mark,
        )
        1 + forwardCount + backwardCount >= board.marksToWin
    }

    private fun countMatchingMarks(
        board: BoardState,
        start: CellPosition,
        direction: Direction,
        mark: Mark,
    ): Int {
        var count = 0
        var position = CellPosition(
            row = start.row + direction.rowStep,
            column = start.column + direction.columnStep,
        )

        while (board.contains(position) && board[position] == mark) {
            count += 1
            position = CellPosition(
                row = position.row + direction.rowStep,
                column = position.column + direction.columnStep,
            )
        }
        return count
    }
}
