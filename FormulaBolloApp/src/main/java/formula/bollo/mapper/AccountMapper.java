package formula.bollo.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import formula.bollo.entity.Account;
import formula.bollo.model.AccountDTO;

@Mapper(componentModel = "spring")
public interface AccountMapper {
    public AccountDTO accountToAccountDTO(Account account);

    @Mapping(target = "emailConfirmed", ignore = true)
    @Mapping(target = "deletedAt", ignore = true)
    @Mapping(target = "tokenVersion", ignore = true)
    @Mapping(target = "confirmationResends", ignore = true)
    public Account accountDTOToAccount(AccountDTO accountDTO);
}
