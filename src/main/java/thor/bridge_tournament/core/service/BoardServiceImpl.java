package thor.bridge_tournament.core.service;

import lombok.AllArgsConstructor;
import thor.bridge_tournament.core.domain.board.Board;
import thor.bridge_tournament.core.mapping.BoardMapper;
import thor.bridge_tournament.core.port.input.BoardService;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.PbnReader;
import thor.bridge_tournament.core.port.dto.board.BoardDetailsDto;
import thor.bridge_tournament.core.mapping.DealMapper;
import thor.bridge_tournament.core.mapping.DoubleDummyMapper;
import thor.bridge_tournament.core.exception.DomainValidationException;

@AllArgsConstructor
public class BoardServiceImpl implements BoardService {
    private final BoardRepository boardRepository;
    private final PbnReader pbnReader;

    @Override
    public int addBoard(int number) {
        Board board = new Board(number);
        return boardRepository.save(BoardMapper.toDto(board));
    }

    @Override
    public int addBoard(int number, String pbn) {
        BoardDetailsDto dto = pbnReader.read(pbn).get(number);
        if (dto == null) throw new DomainValidationException("В PBN нет данных сдачи № " + number + ". Можно создать её без PBN.");
        var board = new Board(number);
        return boardRepository.save(BoardMapper.toDto(new Board(null, number, board.getDealer(), board.getVulnerable(),
                DealMapper.fromDto(dto.deal()), DoubleDummyMapper.fromDto(dto.doubleDummy()))));
    }
}
